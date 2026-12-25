package com.comiclivetranslate.app.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.comiclivetranslate.app.ComicTranslateApp
import com.comiclivetranslate.app.MainActivity
import com.comiclivetranslate.app.R
import com.comiclivetranslate.app.data.preferences.SettingsRepository
import com.comiclivetranslate.app.data.state.UserNavigationEventType
import com.comiclivetranslate.app.domain.detector.AppAllowlistPolicy
import com.comiclivetranslate.app.domain.detector.FrameDiffCalculator
import com.comiclivetranslate.app.domain.detector.NormalizedRect
import com.comiclivetranslate.app.domain.detector.RenderDecision
import com.comiclivetranslate.app.domain.detector.ScreenStabilityTracker
import com.comiclivetranslate.app.domain.detector.StabilityPhase
import com.comiclivetranslate.app.domain.detector.TrackerAction
import com.comiclivetranslate.app.domain.detector.TranslationRenderGuard
import com.comiclivetranslate.app.domain.model.CaptureSessionState
import com.comiclivetranslate.app.domain.model.ModelDownloadState
import com.comiclivetranslate.app.domain.model.OcrEngineMode
import com.comiclivetranslate.app.domain.model.PillStatus
import com.comiclivetranslate.app.domain.model.ReadingZonePreset
import com.comiclivetranslate.app.domain.model.SourceLanguage
import com.comiclivetranslate.app.domain.model.TranslatedBubble
import com.comiclivetranslate.app.domain.translation.TranslationEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

enum class CaptureBackend {
    ACCESSIBILITY_SCREENSHOT,
    MEDIA_PROJECTION,
}

class LiveTranslateService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var captureController: ScreenCaptureController
    private lateinit var accessibilityCaptureController: AccessibilityScreenshotController
    private lateinit var overlayController: OverlayController
    private lateinit var translationEngine: TranslationEngine
    private lateinit var displayManager: DisplayManager

    private val stabilityTracker = ScreenStabilityTracker()
    private val renderGuard = TranslationRenderGuard()

    private var captureBackend: CaptureBackend = CaptureBackend.ACCESSIBILITY_SCREENSHOT
    private var currentLanguage: SourceLanguage = SourceLanguage.JAPANESE
    private var ocrEngineMode: OcrEngineMode = OcrEngineMode.FAST_MLKIT
    private var readingZonePreset: ReadingZonePreset = ReadingZonePreset.FULLSCREEN
    private var topCropPercent: Int = 0
    private var bottomCropPercent: Int = 0
    private var restrictToSelectedApps: Boolean = false
    private var allowedPackages: Set<String> = emptySet()
    private var currentForegroundPackage: String? = null
    private var isSystemOverlayOpen: Boolean = false
    private var isBlockedByAllowlist: Boolean = false

    private var isPaused: Boolean = false
    private var isOwnAppForeground: Boolean = false
    private var isSessionStarted: Boolean = false
    private var isCurrentlyMoving: Boolean = false
    private var clearedUntilNextScrollA11y: Boolean = false
    private var lastLoggedPhase: StabilityPhase = StabilityPhase.IDLE
    private var lastOverlayHiddenTimeNs: Long = 0L
    private var lastRenderedEnglishTexts: List<String> = emptyList()
    private var lastTranslatedBubbles: List<TranslatedBubble> = emptyList()
    private var lastTranslatedLanguage: SourceLanguage? = null

    @Volatile
    private var suppressDiffUntilNs: Long = 0L

    private var settleTimerJob: Job? = null
    private var translationJob: Job? = null
    private var settingsJob: Job? = null
    private var foregroundJob: Job? = null
    private var scrollJob: Job? = null
    private var a11yStateJob: Job? = null
    private var modelStateJob: Job? = null
    private var foregroundPackageJob: Job? = null

    private fun isTranslationSuppressed(): Boolean =
        isPaused || isOwnAppForeground || isSystemOverlayOpen || isBlockedByAllowlist

    private val appContainer
        get() = (application as ComicTranslateApp).container

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (isSessionStarted) {
                onDisplayGeometryChanged()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        captureController = ScreenCaptureController(this)
        accessibilityCaptureController = AccessibilityScreenshotController(this)
        translationEngine = appContainer.createTranslationEngine()
        overlayController = OverlayController(
            context = this,
            onForceTranslate = { forceTranslateNow() },
            onClearScreen = { clearScreenNow() },
            onTogglePeek = { togglePeekMode() },
            onTogglePause = { togglePause() },
            onCycleLanguage = { cycleReadyLanguage() },
            onToggleReadingZone = { toggleReadingZonePreset() },
            onPillPositionSaved = { onRight, yFraction ->
                serviceScope.launch {
                    appContainer.settingsRepository.savePillPosition(onRight, yFraction)
                }
            },
            onStop = { stopSession() },
        )
        displayManager.registerDisplayListener(displayListener, mainHandler)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isSessionStarted) {
            onDisplayGeometryChanged()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSession()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                togglePause()
                return START_NOT_STICKY
            }
            ACTION_START_ACCESSIBILITY -> {
                if (!Settings.canDrawOverlays(this)) {
                    appContainer.serviceStateHolder.setError("Overlay permission required")
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
                    ScrollAcceleratorAccessibilityService.activeInstance == null
                ) {
                    appContainer.serviceStateHolder.setError("Accessibility service not connected")
                    stopSelf()
                    return START_NOT_STICKY
                }

                val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else {
                    0
                }
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification(paused = false),
                    fgsType,
                )

                captureController.stop()
                captureBackend = CaptureBackend.ACCESSIBILITY_SCREENSHOT
                startSessionCommon()
                Log.d(TAG, "SESSION_STARTED backend=ACCESSIBILITY_SCREENSHOT (no red timer)")
            }
            ACTION_START -> {
                if (!Settings.canDrawOverlays(this)) {
                    appContainer.serviceStateHolder.setError("Overlay permission required")
                    stopSelf()
                    return START_NOT_STICKY
                }

                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification(paused = false),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )

                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = IntentCompat.getParcelableExtra(
                    intent,
                    EXTRA_RESULT_DATA,
                    Intent::class.java,
                )
                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    stopSession()
                    return START_NOT_STICKY
                }

                val started = captureController.start(
                    resultCode = resultCode,
                    resultData = resultData,
                    onFrameAvailable = { sample, ts ->
                        serviceScope.launch { onCaptureFrameArrived(sample, ts) }
                    },
                    onProjectionStopped = { stopSession() },
                )
                if (!started) {
                    appContainer.serviceStateHolder.setError("Could not start screen capture")
                    stopSession()
                    return START_NOT_STICKY
                }

                captureBackend = CaptureBackend.MEDIA_PROJECTION
                startSessionCommon()
                Log.d(TAG, "SESSION_STARTED backend=MEDIA_PROJECTION (compatibility)")
            }
        }
        return START_NOT_STICKY
    }

    private fun startSessionCommon() {
        isSessionStarted = true
        isPaused = false
        isCurrentlyMoving = false
        isSystemOverlayOpen = false
        isBlockedByAllowlist = false
        clearedUntilNextScrollA11y = false
        isOwnAppForeground = appContainer.serviceStateHolder.isAppInForeground.value
        currentForegroundPackage = appContainer.serviceStateHolder.currentForegroundPackage.value
        lastLoggedPhase = StabilityPhase.IDLE
        lastTranslatedBubbles = emptyList()
        lastTranslatedLanguage = null
        lastRenderedEnglishTexts = emptyList()
        stabilityTracker.reset()
        accessibilityCaptureController.guard.clearLastCleanFrame()
        renderGuard.invalidate()
        suppressDiffUntilNs = 0L

        appContainer.serviceStateHolder.setAccessibilityConnected(
            ScrollAcceleratorAccessibilityService.activeInstance != null,
        )
        overlayController.show()
        overlayController.setVisibleForOwnApp(!isOwnAppForeground)
        overlayController.updateControlState(status = PillStatus.WAITING, paused = false)
        appContainer.serviceStateHolder.setSessionState(CaptureSessionState.RUNNING)

        observeOwnAppForeground()
        observeForegroundPackage()
        observeAccessibilityScroll()
        observeAccessibilityConnection()
        observeSettings()
        observeModelStates()
    }

    private fun observeForegroundPackage() {
        foregroundPackageJob?.cancel()
        foregroundPackageJob = serviceScope.launch {
            appContainer.serviceStateHolder.currentForegroundPackage.collect { pkg ->
                currentForegroundPackage = pkg
                if (isSessionStarted) {
                    reevaluateAllowlistState(triggerScanOnResume = true)
                }
            }
        }
    }

    private fun reevaluateAllowlistState(triggerScanOnResume: Boolean) {
        val allowed = AppAllowlistPolicy.isAllowed(
            restrictToSelectedApps = restrictToSelectedApps,
            allowedPackages = allowedPackages,
            foregroundPackage = currentForegroundPackage,
        )
        val nowBlocked = !allowed
        if (nowBlocked && !isBlockedByAllowlist) {
            isBlockedByAllowlist = true
            renderGuard.invalidate()
            translationJob?.cancel()
            settleTimerJob?.cancel()
            lastOverlayHiddenTimeNs = overlayController.hideBubblesImmediately()
            overlayController.setPillTemporarilyHidden(true)
            appContainer.serviceStateHolder.setActiveBubbleCount(0)
            Log.d(TAG, "ALLOWLIST_HIDDEN pkg=$currentForegroundPackage")
        } else if (!nowBlocked && isBlockedByAllowlist) {
            isBlockedByAllowlist = false
            overlayController.setPillTemporarilyHidden(false)
            accessibilityCaptureController.guard.clearLastCleanFrame()
            stabilityTracker.reset()
            clearedUntilNextScrollA11y = false
            Log.d(TAG, "ALLOWLIST_RESUMED pkg=$currentForegroundPackage")
            if (triggerScanOnResume && !isTranslationSuppressed()) {
                updatePillStatus(PillStatus.WAITING)
                scheduleSettleTimer(delayOverrideMs = ALLOWLIST_RESUME_DELAY_MS)
            }
        }
    }

    private fun observeModelStates() {
        modelStateJob?.cancel()
        modelStateJob = serviceScope.launch {
            appContainer.modelManager.refreshAllStates()
            var wasActiveReady = appContainer.modelManager.isLanguageReady(currentLanguage)
            appContainer.modelManager.modelStates.collect { states ->
                val nowReady = states[currentLanguage] == ModelDownloadState.Downloaded
                if (wasActiveReady && !nowReady && isSessionStarted) {
                    Log.w(TAG, "ACTIVE_PACK_DELETED lang=${currentLanguage.code}")
                    renderGuard.invalidate()
                    translationJob?.cancel()
                    settleTimerJob?.cancel()
                    translationEngine.evictTranslator(currentLanguage)
                    lastOverlayHiddenTimeNs = overlayController.hideBubblesImmediately()
                    lastTranslatedBubbles = emptyList()
                    lastRenderedEnglishTexts = emptyList()
                    accessibilityCaptureController.guard.clearLastCleanFrame()
                    val badge = "Pack missing: ${currentLanguage.shortTag}"
                    appContainer.serviceStateHolder.setActiveBubbleCount(0)
                    appContainer.serviceStateHolder.setLastScanDiagnostics(badge, emptyList())
                    overlayController.updateDiagnostics(badge, emptyList())
                    overlayController.showPillToast(badge)
                    updatePillStatus(PillStatus.ERROR)
                }
                wasActiveReady = nowReady
            }
        }
    }

    private fun observeAccessibilityConnection() {
        a11yStateJob?.cancel()
        a11yStateJob = serviceScope.launch {
            appContainer.serviceStateHolder.isAccessibilityConnected.collect { connected ->
                if (!isSessionStarted) return@collect
                if (captureBackend == CaptureBackend.ACCESSIBILITY_SCREENSHOT && !connected) {
                    appContainer.serviceStateHolder.setError("Accessibility service disconnected")
                    stopSession()
                } else {
                    overlayController.onAccessibilityConnectionChanged()
                }
            }
        }
    }

    private fun observeAccessibilityScroll() {
        scrollJob?.cancel()
        scrollJob = serviceScope.launch {
            appContainer.serviceStateHolder.navigationEvents.collect { event ->
                if (!isSessionStarted) return@collect
                if (event.type == UserNavigationEventType.SYSTEM_OVERLAY_OPENED) {
                    isSystemOverlayOpen = true
                    renderGuard.invalidate()
                    translationJob?.cancel()
                    settleTimerJob?.cancel()
                    lastOverlayHiddenTimeNs = overlayController.hideBubblesImmediately()
                    appContainer.serviceStateHolder.setActiveBubbleCount(0)
                    Log.d(TAG, "SYSTEM_OVERLAY_OPENED pkg=${event.packageName}")
                    return@collect
                }

                if (isSystemOverlayOpen &&
                    (event.type == UserNavigationEventType.WINDOW_CHANGED || event.type == UserNavigationEventType.SCROLL)
                ) {
                    isSystemOverlayOpen = false
                    Log.d(TAG, "SYSTEM_OVERLAY_CLOSED pkg=${event.packageName}")
                    if (!isTranslationSuppressed()) {
                        accessibilityCaptureController.guard.clearLastCleanFrame()
                        stabilityTracker.reset()
                        clearedUntilNextScrollA11y = false
                        updatePillStatus(PillStatus.WAITING)
                        scheduleSettleTimer(delayOverrideMs = ALLOWLIST_RESUME_DELAY_MS)
                    }
                    return@collect
                }

                if (!isTranslationSuppressed()) {
                    when (event.type) {
                        UserNavigationEventType.SCROLL -> {
                            onUserScrollOrWindowChanged("a11y_scroll", clearEchoHistory = false)
                        }
                        UserNavigationEventType.WINDOW_CHANGED -> {
                            onUserScrollOrWindowChanged("a11y_window_changed", clearEchoHistory = true)
                        }
                        UserNavigationEventType.CONTENT_CHANGED -> {
                            if (captureBackend == CaptureBackend.ACCESSIBILITY_SCREENSHOT &&
                                !clearedUntilNextScrollA11y &&
                                SystemClock.elapsedRealtimeNanos() >= suppressDiffUntilNs
                            ) {
                                scheduleSettleTimer(delayOverrideMs = stabilityTracker.settleDelayMs)
                            }
                        }
                        UserNavigationEventType.SYSTEM_OVERLAY_OPENED -> Unit
                    }
                }
            }
        }
    }

    private fun observeOwnAppForeground() {
        foregroundJob?.cancel()
        foregroundJob = serviceScope.launch {
            appContainer.serviceStateHolder.isAppInForeground.collect { inForeground ->
                isOwnAppForeground = inForeground
                if (inForeground) {
                    Log.d(TAG, "SKIPPED reason=self_app_foreground")
                    renderGuard.invalidate()
                    translationJob?.cancel()
                    settleTimerJob?.cancel()
                    overlayController.setVisibleForOwnApp(false)
                    stabilityTracker.reset()
                    appContainer.serviceStateHolder.setActiveBubbleCount(0)
                } else if (isSessionStarted) {
                    overlayController.setVisibleForOwnApp(true)
                    stabilityTracker.reset()
                    clearedUntilNextScrollA11y = false
                    if (!isPaused) {
                        overlayController.updateControlState(status = PillStatus.WAITING, paused = false)
                        scheduleSettleTimer(delayOverrideMs = stabilityTracker.settleDelayMs)
                    }
                }
            }
        }
    }

    private fun observeSettings() {
        settingsJob?.cancel()
        settingsJob = serviceScope.launch {
            var initialized = false
            appContainer.settingsRepository.settingsFlow.collect { settings ->
                val languageChanged = initialized && settings.sourceLanguage != currentLanguage
                val ocrModeChanged = initialized && settings.ocrEngineMode != ocrEngineMode
                val cropChanged = initialized && (
                    settings.readingZonePreset != readingZonePreset ||
                        settings.topCropPercent != topCropPercent ||
                        settings.bottomCropPercent != bottomCropPercent
                    )

                if (!initialized) {
                    overlayController.restoreInitialPillPosition(
                        onRight = settings.pillOnRight,
                        yFraction = settings.pillYFraction,
                    )
                }

                currentLanguage = settings.sourceLanguage
                ocrEngineMode = settings.ocrEngineMode
                readingZonePreset = settings.readingZonePreset
                topCropPercent = settings.topCropPercent
                bottomCropPercent = settings.bottomCropPercent
                restrictToSelectedApps = settings.restrictToSelectedApps
                allowedPackages = settings.allowedPackages
                stabilityTracker.settleDelayMs = settings.settleDelayMs
                overlayController.updateActiveLanguage(currentLanguage)
                overlayController.updateReadingZonePreset(readingZonePreset)
                overlayController.updateFontScale(settings.fontScalePercent / 100f)
                initialized = true

                reevaluateAllowlistState(triggerScanOnResume = true)

                if (cropChanged && !isOwnAppForeground && !isBlockedByAllowlist && isSessionStarted) {
                    val (cropTop, cropBottom) = computeReadingZonePx()
                    overlayController.showCropPreview(cropTop, cropBottom)
                }

                if ((languageChanged || cropChanged || ocrModeChanged) && !isTranslationSuppressed()) {
                    Log.d(TAG, "HOT_SWAP lang=${currentLanguage.code} ocr=${ocrEngineMode.key} cropChanged=$cropChanged")
                    renderGuard.invalidate()
                    translationJob?.cancel()
                    settleTimerJob?.cancel()
                    clearedUntilNextScrollA11y = false
                    lastTranslatedBubbles = emptyList()
                    lastRenderedEnglishTexts = emptyList()
                    accessibilityCaptureController.guard.clearLastCleanFrame()
                    lastOverlayHiddenTimeNs = overlayController.hideBubblesImmediately()
                    stabilityTracker.reset()
                    if (languageChanged || ocrModeChanged) {
                        scheduleSettleTimer(delayOverrideMs = HOT_SWAP_RESCAN_DELAY_MS)
                    } else {
                        stabilityTracker.requestForceTranslate()
                        launchTranslationJob(force = true)
                    }
                }
            }
        }
    }

    private fun onCaptureFrameArrived(sample: ByteArray, timestampMs: Long) {
        if (captureBackend != CaptureBackend.MEDIA_PROJECTION) return
        if (isTranslationSuppressed() || captureController.awaitingCleanCapture) return
        if (SystemClock.elapsedRealtimeNanos() < suppressDiffUntilNs) return

        val exclusionZones = buildExclusionZones()
        val step = stabilityTracker.onFrameSample(
            sample = sample,
            timestampMs = timestampMs,
            exclusionZones = exclusionZones,
        )

        logPhaseTransition(step.phase, step.diffFraction, step.stableElapsedMs)

        if (step.phase == StabilityPhase.TRANSLATED_IDLE) {
            isCurrentlyMoving = false
            updatePillStatus(PillStatus.ACTIVE)
            return
        }

        if (step.phase == StabilityPhase.MOVING || step.action == TrackerAction.HIDE_OVERLAY) {
            onUserScrollOrWindowChanged("frame_diff", clearEchoHistory = false)
            return
        }

        if (step.action == TrackerAction.TRANSLATE) {
            settleTimerJob?.cancel()
            isCurrentlyMoving = false
            launchTranslationJob(force = false)
            return
        }

        if (step.phase == StabilityPhase.WAITING) {
            isCurrentlyMoving = false
            updatePillStatus(PillStatus.WAITING)
            scheduleSettleTimer()
        }
    }

    private fun onUserScrollOrWindowChanged(source: String, clearEchoHistory: Boolean) {
        isCurrentlyMoving = true
        clearedUntilNextScrollA11y = false
        renderGuard.invalidate()
        translationJob?.cancel()
        settleTimerJob?.cancel()
        lastOverlayHiddenTimeNs = overlayController.hideBubblesImmediately()

        if (captureBackend == CaptureBackend.MEDIA_PROJECTION) {
            captureController.drainPendingImages()
            stabilityTracker.reset()
        }

        if (clearEchoHistory) {
            lastRenderedEnglishTexts = emptyList()
            lastTranslatedBubbles = emptyList()
            accessibilityCaptureController.guard.clearLastCleanFrame()
        }
        appContainer.serviceStateHolder.setActiveBubbleCount(0)
        updatePillStatus(PillStatus.WAITING)
        Log.d(TAG, "INSTANT_HIDE source=$source gen=${renderGuard.currentGeneration()}")

        val debounceMs = if (clearEchoHistory && captureBackend == CaptureBackend.ACCESSIBILITY_SCREENSHOT) {
            WINDOW_SWITCH_DEBOUNCE_MS
        } else {
            stabilityTracker.settleDelayMs
        }
        scheduleSettleTimer(delayOverrideMs = debounceMs)
    }

    private fun scheduleSettleTimer(delayOverrideMs: Long = stabilityTracker.settleDelayMs) {
        settleTimerJob?.cancel()
        settleTimerJob = serviceScope.launch {
            delay(delayOverrideMs)
            isCurrentlyMoving = false
            if (isTranslationSuppressed()) return@launch

            if (captureBackend == CaptureBackend.ACCESSIBILITY_SCREENSHOT) {
                if (!clearedUntilNextScrollA11y) {
                    launchTranslationJob(force = false)
                }
            } else {
                val latestSample = captureController.getLastSample() ?: return@launch
                if (stabilityTracker.isReadyToTranslate(latestSample, buildExclusionZones())) {
                    launchTranslationJob(force = false)
                } else {
                    updatePillStatus(PillStatus.ACTIVE)
                }
            }
        }
    }

    private fun launchTranslationJob(force: Boolean) {
        translationJob?.cancel()
        val myGeneration = renderGuard.currentGeneration()
        translationJob = serviceScope.launch {
            if (captureBackend == CaptureBackend.ACCESSIBILITY_SCREENSHOT) {
                translateViaAccessibilityScreenshot(force = force, startedGeneration = myGeneration)
            } else {
                translateViaMediaProjection(force = force, startedGeneration = myGeneration)
            }
        }
    }

    private suspend fun ensureActiveLanguagePackReady(startedGeneration: Long): Boolean {
        val lang = currentLanguage
        if (appContainer.modelManager.isLanguageReady(lang)) return true

        if (!isNetworkAvailable()) {
            val badge = "Need internet for ${lang.shortTag} pack"
            appContainer.serviceStateHolder.setLastScanDiagnostics(badge, emptyList())
            overlayController.updateDiagnostics(badge, emptyList())
            overlayController.showPillToast(badge)
            updatePillStatus(PillStatus.ERROR)
            return false
        }

        val downloadingBadge = "Downloading ${lang.shortTag}…"
        overlayController.updateDiagnostics(downloadingBadge, emptyList())
        overlayController.showPillToast(downloadingBadge)
        overlayController.updateControlState(status = PillStatus.TRANSLATING, paused = false)

        val result = appContainer.modelManager.downloadModel(lang)
        if (renderGuard.currentGeneration() != startedGeneration) return false
        if (result.isSuccess) return true

        val failBadge = "Need internet for ${lang.shortTag} pack"
        appContainer.serviceStateHolder.setLastScanDiagnostics(failBadge, emptyList())
        overlayController.updateDiagnostics(failBadge, emptyList())
        overlayController.showPillToast(failBadge)
        updatePillStatus(PillStatus.ERROR)
        return false
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun toggleReadingZonePreset() {
        val next = if (readingZonePreset == ReadingZonePreset.FULLSCREEN) {
            ReadingZonePreset.BROWSER_ADAPTIVE
        } else {
            ReadingZonePreset.FULLSCREEN
        }
        val (screenW, screenH) = activeScreenSize()
        val isPortrait = screenH >= screenW
        val pct = next.resolveTopCropPercent(isPortrait, 0)
        val toast = if (next == ReadingZonePreset.FULLSCREEN) {
            "Crop: Fullscreen (0%)"
        } else {
            "Crop: Browser (${pct}%)"
        }
        overlayController.showPillToast(toast)
        serviceScope.launch {
            appContainer.settingsRepository.selectReadingZonePreset(next)
        }
    }

    private fun cycleReadyLanguage() {
        val next = SourceLanguage.nextReadyLanguage(
            current = currentLanguage,
            readyLanguages = appContainer.modelManager.readyLanguages(),
        )
        if (next == null) {
            overlayController.showPillToast("Download more packs in app")
            return
        }
        overlayController.showPillToast("Switched to ${next.displayName}")
        serviceScope.launch {
            appContainer.settingsRepository.setSourceLanguage(next)
        }
    }

    private suspend fun translateViaAccessibilityScreenshot(force: Boolean, startedGeneration: Long) {
        if (isTranslationSuppressed()) return

        appContainer.serviceStateHolder.setTranslating(true)
        overlayController.updateControlState(status = PillStatus.TRANSLATING, paused = false)

        try {
            if (!ensureActiveLanguagePackReady(startedGeneration)) return
            // Anti self-capture: if overlay is visible, hide synchronously + wait 70ms;
            // if already hidden (e.g. instant hide on scroll), capture immediately with 0ms extra delay!
            if (overlayController.hasVisibleBubbles()) {
                lastOverlayHiddenTimeNs = overlayController.hideBubblesImmediately()
                appContainer.serviceStateHolder.setActiveBubbleCount(0)
                delay(A11Y_HIDE_SETTLE_MS)
            }

            if (renderGuard.currentGeneration() != startedGeneration) {
                Log.d(TAG, "SKIPPED reason=stale_before_a11y_capture")
                return
            }

            val (cropTopPx, cropBottomPx) = computeReadingZonePx()
            Log.d(TAG, "A11Y_CAPTURING cropTop=$cropTopPx cropBottom=$cropBottomPx force=$force lang=${currentLanguage.code}")

            val outcome = accessibilityCaptureController.captureReadingZone(cropTopPx, cropBottomPx)

            if (renderGuard.currentGeneration() != startedGeneration) {
                if (outcome is AccessibilityCaptureOutcome.Success) outcome.crop.bitmap.recycle()
                Log.d(TAG, "SKIPPED reason=stale_after_a11y_capture")
                return
            }

            when (outcome) {
                is AccessibilityCaptureOutcome.NoAccessibilityAccess -> {
                    val badge = "A11y Cap: Toggle OFF/ON"
                    appContainer.serviceStateHolder.setLastScanDiagnostics(badge, emptyList())
                    overlayController.updateDiagnostics(badge, emptyList())
                    overlayController.showPillToast(badge)
                    updatePillStatus(PillStatus.ERROR)
                    return
                }
                is AccessibilityCaptureOutcome.SecureWindowBlocked -> {
                    Log.d(TAG, "SKIPPED reason=a11y_secure_window")
                    handleSecureWindowBlocked()
                    return
                }
                is AccessibilityCaptureOutcome.Failed -> {
                    val badge = "Capture err (${outcome.errorCode}) — use Compat"
                    appContainer.serviceStateHolder.setLastScanDiagnostics(badge, emptyList())
                    overlayController.updateDiagnostics(badge, emptyList())
                    overlayController.showPillToast(badge)
                    updatePillStatus(PillStatus.ERROR)
                    return
                }
                is AccessibilityCaptureOutcome.Success -> {
                    val exclusionZones = buildExclusionZones()
                    if (FrameDiffCalculator.isBlackSecureScreen(outcome.fullLumaSample, exclusionZones)) {
                        outcome.crop.bitmap.recycle()
                        Log.d(TAG, "SKIPPED reason=flag_secure_black_screen")
                        handleSecureWindowBlocked()
                        return
                    }

                    // Zero-Redundant-OCR Guard: if clean screen is unchanged (<1.5% diff), restore bubbles in 0ms
                    if (!force &&
                        lastTranslatedBubbles.isNotEmpty() &&
                        lastTranslatedLanguage == currentLanguage &&
                        accessibilityCaptureController.guard.isRedundantCleanFrame(
                            outcome.fullLumaSample,
                            exclusionZones,
                        )
                    ) {
                        outcome.crop.bitmap.recycle()
                        Log.d(TAG, "ZERO_REDUNDANT_OCR_HIT count=${lastTranslatedBubbles.size}")
                        overlayController.updateBubbles(lastTranslatedBubbles)
                        appContainer.serviceStateHolder.setActiveBubbleCount(lastTranslatedBubbles.size)
                        overlayController.updateDiagnostics("Cache • 0ms", appContainer.serviceStateHolder.state.value.lastScanEntries)
                        updatePillStatus(PillStatus.ACTIVE)
                        return
                    }

                    val pillExclusion = overlayController.getControlExclusionRect(outcome.screenWidth, outcome.screenHeight)
                    val frameResult = try {
                        translationEngine.translateFrame(
                            bitmap = outcome.crop.bitmap,
                            sourceLanguage = currentLanguage,
                            ocrEngineMode = ocrEngineMode,
                            recentRenderedEnglish = lastRenderedEnglishTexts,
                        )
                    } finally {
                        outcome.crop.bitmap.recycle()
                    }

                    val mappedBubbles = mapAndFilterBubbles(
                        rawBubbles = frameResult.bubbles,
                        cropTopPx = outcome.crop.cropTopPx,
                        scaleX = outcome.crop.scaleToScreenX,
                        scaleY = outcome.crop.scaleToScreenY,
                        screenW = outcome.screenWidth,
                        screenH = outcome.screenHeight,
                        pillExclusion = pillExclusion,
                    )

                    when (
                        renderGuard.decide(
                            startedGeneration = startedGeneration,
                            isMoving = isCurrentlyMoving,
                            isPaused = isPaused,
                            isOwnAppForeground = isOwnAppForeground,
                            bubbleCount = mappedBubbles.size,
                        )
                    ) {
                        RenderDecision.DROP_STALE -> {
                            Log.d(TAG, "SKIPPED reason=stale_generation_dropped")
                            return
                        }
                        RenderDecision.CLEAR_EMPTY -> {
                            lastOverlayHiddenTimeNs = overlayController.hideBubblesImmediately()
                            lastRenderedEnglishTexts = emptyList()
                            lastTranslatedBubbles = emptyList()
                            lastTranslatedLanguage = currentLanguage
                            accessibilityCaptureController.guard.recordCleanFrame(outcome.fullLumaSample)
                            appContainer.serviceStateHolder.setActiveBubbleCount(0)
                            appContainer.serviceStateHolder.setLastScanDiagnostics(frameResult.engineBadge, emptyList())
                            overlayController.updateDiagnostics(frameResult.engineBadge, emptyList())
                        }
                        RenderDecision.RENDER_BUBBLES -> {
                            lastRenderedEnglishTexts = mappedBubbles.map { it.translatedText }
                            lastTranslatedBubbles = mappedBubbles
                            lastTranslatedLanguage = currentLanguage
                            accessibilityCaptureController.guard.recordCleanFrame(outcome.fullLumaSample)
                            suppressDiffUntilNs = SystemClock.elapsedRealtimeNanos() + A11Y_POST_RENDER_SUPPRESS_NS
                            overlayController.updateBubbles(mappedBubbles)
                            appContainer.serviceStateHolder.setActiveBubbleCount(mappedBubbles.size)
                            appContainer.serviceStateHolder.setLastScanDiagnostics(
                                badge = frameResult.engineBadge,
                                entries = frameResult.debugEntries,
                            )
                            overlayController.updateDiagnostics(frameResult.engineBadge, frameResult.debugEntries)
                        }
                    }
                    updatePillStatus(PillStatus.ACTIVE)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Accessibility translation failed: ${e.message}", e)
            appContainer.serviceStateHolder.setError(e.localizedMessage ?: "Translation error")
            updatePillStatus(PillStatus.WAITING)
        } finally {
            appContainer.serviceStateHolder.setTranslating(false)
        }
    }

    private suspend fun translateViaMediaProjection(force: Boolean, startedGeneration: Long) {
        if (isTranslationSuppressed()) return

        appContainer.serviceStateHolder.setTranslating(true)
        overlayController.updateControlState(status = PillStatus.TRANSLATING, paused = false)

        try {
            if (!ensureActiveLanguagePackReady(startedGeneration)) return
            val hadVisibleOverlay = overlayController.hasVisibleBubbles()
            if (hadVisibleOverlay) {
                captureController.awaitingCleanCapture = true
                lastOverlayHiddenTimeNs = overlayController.hideBubblesImmediately()
                appContainer.serviceStateHolder.setActiveBubbleCount(0)
                captureController.drainPendingImages()
                waitForFreshCleanFrame(minTimestampNs = lastOverlayHiddenTimeNs + 80_000_000L, minWaitMs = 110L)
                captureController.awaitingCleanCapture = false
            } else if (lastOverlayHiddenTimeNs > 0L && !captureController.hasCleanFrameAfter(lastOverlayHiddenTimeNs + 60_000_000L)) {
                captureController.awaitingCleanCapture = true
                waitForFreshCleanFrame(minTimestampNs = lastOverlayHiddenTimeNs + 60_000_000L, minWaitMs = 80L)
                captureController.awaitingCleanCapture = false
            }

            if (renderGuard.currentGeneration() != startedGeneration) {
                Log.d(TAG, "SKIPPED reason=stale_before_capture")
                return
            }

            val currentSample = captureController.getLastSample()
            if (currentSample != null && FrameDiffCalculator.isBlackSecureScreen(currentSample, buildExclusionZones())) {
                Log.d(TAG, "SKIPPED reason=flag_secure_black_screen")
                handleSecureWindowBlocked()
                return
            }

            val (cropTopPx, cropBottomPx) = computeReadingZonePx()
            Log.d(TAG, "CAPTURING cropTop=$cropTopPx cropBottom=$cropBottomPx force=$force lang=${currentLanguage.code}")

            val captured = withContext(Dispatchers.Default) {
                captureController.captureCroppedReadingZone(cropTopPx, cropBottomPx)
            }
            if (captured == null) {
                Log.d(TAG, "SKIPPED reason=no_frame_available")
                updatePillStatus(PillStatus.WAITING)
                return
            }

            val (screenW, screenH) = captureController.getScreenSize()
            val pillExclusion = overlayController.getControlExclusionRect(screenW, screenH)

            val frameResult = try {
                translationEngine.translateFrame(
                    bitmap = captured.bitmap,
                    sourceLanguage = currentLanguage,
                    ocrEngineMode = ocrEngineMode,
                    recentRenderedEnglish = lastRenderedEnglishTexts,
                )
            } finally {
                captured.bitmap.recycle()
            }

            val mappedBubbles = mapAndFilterBubbles(
                rawBubbles = frameResult.bubbles,
                cropTopPx = captured.cropTopPx,
                scaleX = captured.scaleToScreenX,
                scaleY = captured.scaleToScreenY,
                screenW = screenW,
                screenH = screenH,
                pillExclusion = pillExclusion,
            )

            when (
                renderGuard.decide(
                    startedGeneration = startedGeneration,
                    isMoving = isCurrentlyMoving,
                    isPaused = isPaused,
                    isOwnAppForeground = isOwnAppForeground,
                    bubbleCount = mappedBubbles.size,
                )
            ) {
                RenderDecision.DROP_STALE -> {
                    Log.d(TAG, "SKIPPED reason=stale_generation_dropped")
                    return
                }
                RenderDecision.CLEAR_EMPTY -> {
                    lastOverlayHiddenTimeNs = overlayController.hideBubblesImmediately()
                    lastRenderedEnglishTexts = emptyList()
                    appContainer.serviceStateHolder.setActiveBubbleCount(0)
                    appContainer.serviceStateHolder.setLastScanDiagnostics(
                        badge = frameResult.engineBadge,
                        entries = emptyList(),
                    )
                    overlayController.updateDiagnostics(frameResult.engineBadge, emptyList())
                    val emptySample = captureController.getLastSample()
                    if (emptySample != null && renderGuard.currentGeneration() == startedGeneration) {
                        stabilityTracker.onEmptyPanelSettled(emptySample)
                    }
                }
                RenderDecision.RENDER_BUBBLES -> {
                    lastRenderedEnglishTexts = mappedBubbles.map { it.translatedText }
                    suppressDiffUntilNs = SystemClock.elapsedRealtimeNanos() + POST_OVERLAY_SETTLE_NS
                    overlayController.updateBubbles(mappedBubbles)
                    appContainer.serviceStateHolder.setActiveBubbleCount(mappedBubbles.size)
                    appContainer.serviceStateHolder.setLastScanDiagnostics(
                        badge = frameResult.engineBadge,
                        entries = frameResult.debugEntries,
                    )
                    overlayController.updateDiagnostics(frameResult.engineBadge, frameResult.debugEntries)
                    delay(POST_OVERLAY_SETTLE_MS)
                    if (renderGuard.currentGeneration() == startedGeneration && !isPaused && !isOwnAppForeground) {
                        withContext(Dispatchers.Default) {
                            captureController.tryAcquireFreshImageNow()
                        }
                        val postSample = captureController.getLastSample()
                        if (postSample != null) {
                            stabilityTracker.onTranslationRendered(postSample)
                        }
                    }
                    suppressDiffUntilNs = 0L
                }
            }

            updatePillStatus(PillStatus.ACTIVE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Translation failed: ${e.message}", e)
            appContainer.serviceStateHolder.setError(e.localizedMessage ?: "Translation error")
            updatePillStatus(PillStatus.WAITING)
        } finally {
            captureController.awaitingCleanCapture = false
            appContainer.serviceStateHolder.setTranslating(false)
        }
    }

    private fun handleSecureWindowBlocked() {
        lastOverlayHiddenTimeNs = overlayController.hideBubblesImmediately()
        lastRenderedEnglishTexts = emptyList()
        lastTranslatedBubbles = emptyList()
        appContainer.serviceStateHolder.setActiveBubbleCount(0)
        appContainer.serviceStateHolder.setLastScanDiagnostics("Blocked: Incognito/DRM", emptyList())
        overlayController.updateDiagnostics("Blocked: Incognito/DRM", emptyList())
        updatePillStatus(PillStatus.ACTIVE)
    }

    private suspend fun waitForFreshCleanFrame(minTimestampNs: Long, minWaitMs: Long) {
        var waited = 0L
        while (waited < 260L) {
            delay(16L)
            waited += 16L
            if (waited >= minWaitMs) {
                if (captureController.hasCleanFrameAfter(minTimestampNs)) return
                val acquired = withContext(Dispatchers.Default) {
                    captureController.tryAcquireFreshImageNow()
                }
                if (acquired && captureController.hasCleanFrameAfter(minTimestampNs)) return
            }
        }
    }

    private fun activeScreenSize(): Pair<Int, Int> {
        return if (captureBackend == CaptureBackend.ACCESSIBILITY_SCREENSHOT) {
            accessibilityCaptureController.getScreenSize()
        } else {
            captureController.getScreenSize()
        }
    }

    private fun activeSystemBarHeights(): Pair<Int, Int> {
        return if (captureBackend == CaptureBackend.ACCESSIBILITY_SCREENSHOT) {
            accessibilityCaptureController.getSystemBarHeights()
        } else {
            captureController.getSystemBarHeights()
        }
    }

    private fun computeReadingZonePx(): Pair<Int, Int> {
        val (screenW, screenH) = activeScreenSize()
        if (screenH <= 0) return 0 to 0
        val isPortrait = screenH >= screenW
        val effectiveTopPercent = readingZonePreset.resolveTopCropPercent(isPortrait, topCropPercent)
        val effectiveBottomPercent = readingZonePreset.resolveBottomCropPercent(bottomCropPercent)
        val (statusBarH, navBarH) = activeSystemBarHeights()
        val extraTop = (screenH * effectiveTopPercent) / 100
        val extraBottom = (screenH * effectiveBottomPercent) / 100
        val cropTop = (statusBarH + extraTop).coerceIn(0, (screenH * 0.45f).toInt())
        val cropBottom = (screenH - navBarH - extraBottom).coerceIn((cropTop + 64).coerceAtMost(screenH), screenH)
        return cropTop to cropBottom
    }

    private fun buildExclusionZones(): List<NormalizedRect> {
        val (screenW, screenH) = activeScreenSize()
        if (screenW <= 0 || screenH <= 0) return emptyList()

        val (cropTopPx, cropBottomPx) = computeReadingZonePx()
        val zones = ArrayList<NormalizedRect>(3)

        val topFraction = (cropTopPx.toFloat() / screenH).coerceAtLeast(0.05f)
        zones.add(NormalizedRect(0f, 0f, 1f, topFraction))

        val bottomFraction = (cropBottomPx.toFloat() / screenH).coerceAtMost(0.95f)
        zones.add(NormalizedRect(0f, bottomFraction, 1f, 1f))

        overlayController.getControlExclusionRect(screenW, screenH)?.let { zones.add(it) }
        return zones
    }

    private fun mapAndFilterBubbles(
        rawBubbles: List<TranslatedBubble>,
        cropTopPx: Int,
        scaleX: Float,
        scaleY: Float,
        screenW: Int,
        screenH: Int,
        pillExclusion: NormalizedRect?,
    ): List<TranslatedBubble> {
        return rawBubbles.mapNotNull { b ->
            val mapped = b.copy(
                left = (b.left * scaleX).roundToInt(),
                top = (b.top * scaleY).roundToInt() + cropTopPx,
                right = (b.right * scaleX).roundToInt(),
                bottom = (b.bottom * scaleY).roundToInt() + cropTopPx,
                estimatedLineHeightPx = (b.estimatedLineHeightPx * scaleY).roundToInt().coerceAtLeast(18),
            )
            if (pillExclusion != null && screenW > 0 && screenH > 0) {
                val cx = ((mapped.left + mapped.right) * 0.5f) / screenW
                val cy = ((mapped.top + mapped.bottom) * 0.5f) / screenH
                if (pillExclusion.contains(cx, cy)) return@mapNotNull null
            }
            mapped
        }
    }

    private fun onDisplayGeometryChanged() {
        val resized = if (captureBackend == CaptureBackend.MEDIA_PROJECTION) {
            captureController.handleDisplayChange()
        } else {
            true
        }
        if (resized) {
            renderGuard.invalidate()
            translationJob?.cancel()
            settleTimerJob?.cancel()
            lastTranslatedBubbles = emptyList()
            accessibilityCaptureController.guard.clearLastCleanFrame()
            overlayController.onDisplayChanged()
            stabilityTracker.reset()
            appContainer.serviceStateHolder.setActiveBubbleCount(0)
        }
    }

    private fun forceTranslateNow() {
        if (isOwnAppForeground) return
        if (isPaused) {
            isPaused = false
            appContainer.serviceStateHolder.setSessionState(CaptureSessionState.RUNNING)
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification(paused = false))
        }
        Log.d(TAG, "FORCE_TRANSLATE_REQUESTED")
        isCurrentlyMoving = false
        clearedUntilNextScrollA11y = false
        suppressDiffUntilNs = 0L
        settleTimerJob?.cancel()
        renderGuard.invalidate()
        overlayController.showPillToast("Scanning…")
        stabilityTracker.requestForceTranslate()
        launchTranslationJob(force = true)
    }

    private fun clearScreenNow() {
        Log.d(TAG, "SKIPPED reason=user_cleared_screen")
        val clearGen = renderGuard.invalidate()
        translationJob?.cancel()
        settleTimerJob?.cancel()
        clearedUntilNextScrollA11y = true
        lastTranslatedBubbles = emptyList()
        suppressDiffUntilNs = SystemClock.elapsedRealtimeNanos() + POST_OVERLAY_SETTLE_NS
        lastOverlayHiddenTimeNs = overlayController.hideBubblesImmediately()
        stabilityTracker.clearUntilNextScroll()
        appContainer.serviceStateHolder.setActiveBubbleCount(0)
        updatePillStatus(PillStatus.ACTIVE)
        overlayController.showPillToast("Cleared — scroll to resume")

        if (captureBackend == CaptureBackend.MEDIA_PROJECTION) {
            serviceScope.launch {
                delay(180L)
                if (renderGuard.currentGeneration() == clearGen && !isPaused && !isOwnAppForeground) {
                    withContext(Dispatchers.Default) {
                        captureController.tryAcquireFreshImageNow()
                    }
                    val cleanSample = captureController.getLastSample()
                    if (cleanSample != null) {
                        stabilityTracker.clearUntilNextScroll(cleanSample)
                    }
                }
                suppressDiffUntilNs = 0L
            }
        } else {
            suppressDiffUntilNs = 0L
        }
    }

    private fun togglePeekMode() {
        val peeking = overlayController.togglePeek()
        appContainer.serviceStateHolder.setPeeking(peeking)
        overlayController.showPillToast(if (peeking) "Peek ON (Original)" else "Peek OFF")
    }

    private fun togglePause() {
        isPaused = !isPaused
        renderGuard.invalidate()
        translationJob?.cancel()
        settleTimerJob?.cancel()
        suppressDiffUntilNs = 0L
        if (isPaused) {
            Log.d(TAG, "SKIPPED reason=user_paused")
            overlayController.clearBubbles()
            captureController.clearCachedBitmap()
            stabilityTracker.reset()
            appContainer.serviceStateHolder.setSessionState(CaptureSessionState.PAUSED)
            overlayController.updateControlState(status = PillStatus.PAUSED, paused = true)
            overlayController.showPillToast("Paused")
        } else {
            Log.d(TAG, "RESUMED_SCANNING")
            isCurrentlyMoving = false
            clearedUntilNextScrollA11y = false
            stabilityTracker.reset()
            stabilityTracker.requestForceTranslate()
            appContainer.serviceStateHolder.setSessionState(CaptureSessionState.RUNNING)
            overlayController.updateControlState(status = PillStatus.WAITING, paused = false)
            overlayController.showPillToast("Resumed")
            launchTranslationJob(force = true)
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(paused = isPaused))
    }

    private fun updatePillStatus(status: PillStatus) {
        if (isPaused) return
        appContainer.serviceStateHolder.setPillStatus(status)
        overlayController.updateControlState(status = status, paused = false)
    }

    private fun logPhaseTransition(phase: StabilityPhase, diff: Float, elapsedMs: Long) {
        if (phase != lastLoggedPhase) {
            when (phase) {
                StabilityPhase.MOVING -> Log.d(TAG, "MOVING diff=${"%.3f".format(diff)}")
                StabilityPhase.WAITING -> Log.d(TAG, "WAITING elapsed=${elapsedMs}ms target=${stabilityTracker.settleDelayMs}ms")
                StabilityPhase.TRANSLATED_IDLE -> Log.d(TAG, "TRANSLATED_IDLE (0% CPU)")
                StabilityPhase.ACTIVE -> Log.d(TAG, "ACTIVE (idle_sleep)")
                StabilityPhase.IDLE -> Unit
            }
            lastLoggedPhase = phase
        }
    }

    private fun stopSession() {
        isSessionStarted = false
        renderGuard.invalidate()
        translationJob?.cancel()
        settleTimerJob?.cancel()
        settingsJob?.cancel()
        foregroundJob?.cancel()
        scrollJob?.cancel()
        a11yStateJob?.cancel()
        modelStateJob?.cancel()
        foregroundPackageJob?.cancel()
        overlayController.destroy()
        captureController.stop()
        appContainer.serviceStateHolder.setSessionState(CaptureSessionState.STOPPED)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        isSessionStarted = false
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        serviceScope.cancel()
        overlayController.destroy()
        captureController.stop()
        accessibilityCaptureController.shutdown()
        translationEngine.close()
        appContainer.serviceStateHolder.setSessionState(CaptureSessionState.STOPPED)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(paused: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LiveTranslateService::class.java).apply { action = ACTION_TOGGLE_PAUSE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, LiveTranslateService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(
                getString(if (paused) R.string.notification_text_paused else R.string.notification_text_running),
            )
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .addAction(
                0,
                getString(if (paused) R.string.notification_action_resume else R.string.notification_action_pause),
                toggleIntent,
            )
            .addAction(0, getString(R.string.notification_action_stop), stopIntent)
            .build()
    }

    companion object {
        private const val TAG = "ComicLiveTranslate"
        private const val CHANNEL_ID = "comic_live_translate_channel"
        private const val NOTIFICATION_ID = 1001
        private const val POST_OVERLAY_SETTLE_MS = 250L
        private const val POST_OVERLAY_SETTLE_NS = 250_000_000L
        private const val A11Y_HIDE_SETTLE_MS = 70L
        private const val A11Y_POST_RENDER_SUPPRESS_NS = 300_000_000L
        private const val WINDOW_SWITCH_DEBOUNCE_MS = 500L
        private const val HOT_SWAP_RESCAN_DELAY_MS = 150L
        private const val ALLOWLIST_RESUME_DELAY_MS = 350L

        const val ACTION_START = "com.comiclivetranslate.app.action.START"
        const val ACTION_START_ACCESSIBILITY = "com.comiclivetranslate.app.action.START_ACCESSIBILITY"
        const val ACTION_STOP = "com.comiclivetranslate.app.action.STOP"
        const val ACTION_TOGGLE_PAUSE = "com.comiclivetranslate.app.action.TOGGLE_PAUSE"

        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        fun startAccessibilityIntent(context: Context): Intent {
            return Intent(context, LiveTranslateService::class.java).apply {
                action = ACTION_START_ACCESSIBILITY
            }
        }

        fun startIntent(context: Context, resultCode: Int, resultData: Intent): Intent {
            return Intent(context, LiveTranslateService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
        }

        fun stopIntent(context: Context): Intent {
            return Intent(context, LiveTranslateService::class.java).apply {
                action = ACTION_STOP
            }
        }
    }
}
