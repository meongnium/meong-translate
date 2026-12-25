package com.comiclivetranslate.app.service

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LayersClear
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.comiclivetranslate.app.R
import com.comiclivetranslate.app.domain.detector.NormalizedRect
import com.comiclivetranslate.app.domain.grouping.BubbleLayoutResolver
import com.comiclivetranslate.app.domain.model.PillStatus
import com.comiclivetranslate.app.domain.model.ReadingZonePreset
import com.comiclivetranslate.app.domain.model.ScanDebugEntry
import com.comiclivetranslate.app.domain.model.SourceLanguage
import com.comiclivetranslate.app.domain.model.TranslatedBubble
import kotlinx.coroutines.delay
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Manages WindowManager overlay layers:
 * 1. Click-through Native Typesetting Overlay (TYPE_ACCESSIBILITY_OVERLAY at alpha=1.0f when
 *    Accessibility is connected; falls back to TYPE_APPLICATION_OVERLAY otherwise).
 *    100% opaque solid fills (#FFFFFF / #141414), generous horizontal expansion max(14dp, 22%*lineHeight).
 * 2. Compact-by-default Floating Control Pill with isolated drag handle (never swallows button clicks),
 *    40dp action buttons, 1.5s mini status toast, and ScanInspectorActivity launcher.
 */
class OverlayController(
    private val context: Context,
    private val onForceTranslate: () -> Unit,
    private val onClearScreen: () -> Unit,
    private val onTogglePeek: () -> Unit,
    private val onTogglePause: () -> Unit,
    private val onCycleLanguage: () -> Unit,
    private val onToggleReadingZone: () -> Unit,
    private val onPillPositionSaved: (onRight: Boolean, yFraction: Float) -> Unit,
    private val onStop: () -> Unit,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    // Layer 1: Click-through translation bubbles + optional 1s crop preview lines
    private var layer1WindowManager: WindowManager? = null
    private var layer1UsesAccessibility: Boolean = false
    private var translationContainer: FrameLayout? = null
    private var translationLifecycle: OverlayLifecycleOwner? = null
    private var bubbles by mutableStateOf<List<TranslatedBubble>>(emptyList())
    private var cropPreviewBounds by mutableStateOf<Pair<Int, Int>?>(null)
    private var isPeeking by mutableStateOf(false)
    private var isOwnAppHidden: Boolean = false
    private var windowOffsetX by mutableIntStateOf(0)
    private var windowOffsetY by mutableIntStateOf(0)

    // Layer 2: Compact-by-default draggable control
    private var controlView: ComposeView? = null
    private var controlLifecycle: OverlayLifecycleOwner? = null
    private var controlParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null
    private var pillStatus by mutableStateOf(PillStatus.WAITING)
    private var isPaused by mutableStateOf(false)
    private var isCompact by mutableStateOf(true)
    private var interactionTick by mutableIntStateOf(0)
    private var engineBadge by mutableStateOf("")
    private var activeLanguage by mutableStateOf(SourceLanguage.JAPANESE)
    private var readingZonePreset by mutableStateOf(ReadingZonePreset.FULLSCREEN)
    private var fontScale by mutableFloatStateOf(1.0f)
    private var pillToastMessage by mutableStateOf<String?>(null)
    private var pillToastTick by mutableIntStateOf(0)
    private var initialPillOnRight: Boolean = false
    private var initialPillYFraction: Float = 0.22f

    private val clearCropPreviewRunnable = Runnable {
        cropPreviewBounds = null
        syncTranslationContainerVisibility()
    }

    fun show() {
        runOnMain {
            attachTranslationLayer()
            attachControlLayer()
        }
    }

    fun updateBubbles(newBubbles: List<TranslatedBubble>) {
        runOnMain {
            val (screenW, screenH) = currentScreenSize()
            val density = context.resources.displayMetrics.density
            val minPadXPx = (14 * density).roundToInt()
            val minPadYPx = (12 * density).roundToInt()

            // Wide horizontal expansion max(14dp, 22% * lineHeight) so edge letters (AY, PRU, TÁN) are 100% covered
            val expanded = newBubbles.map { b ->
                val padX = max(minPadXPx, (b.estimatedLineHeightPx * 0.22f).roundToInt())
                val padY = max(minPadYPx, (b.estimatedLineHeightPx * 0.20f).roundToInt())
                b.copy(
                    left = (b.left - padX).coerceAtLeast(0),
                    top = (b.top - padY).coerceAtLeast(0),
                    right = (b.right + padX).coerceAtMost(screenW),
                    bottom = (b.bottom + padY).coerceAtMost(screenH),
                )
            }
            val minW = (68 * density).roundToInt()
            val minH = (36 * density).roundToInt()
            val gap = (6 * density).roundToInt()
            bubbles = BubbleLayoutResolver.resolveOverlaps(
                bubbles = expanded,
                screenWidth = screenW,
                screenHeight = screenH,
                minWidthPx = minW,
                minHeightPx = minH,
                gapPx = gap,
            )
            isPeeking = false
            syncTranslationContainerVisibility()
        }
    }

    fun showCropPreview(topPx: Int, bottomPx: Int) {
        runOnMain {
            mainHandler.removeCallbacks(clearCropPreviewRunnable)
            cropPreviewBounds = topPx to bottomPx
            syncTranslationContainerVisibility()
            mainHandler.postDelayed(clearCropPreviewRunnable, 1000L)
        }
    }

    fun showPillToast(message: String) {
        runOnMain {
            pillToastMessage = message
            pillToastTick++
            bumpInteraction()
        }
    }

    fun updateActiveLanguage(language: SourceLanguage) {
        runOnMain {
            activeLanguage = language
        }
    }

    fun updateReadingZonePreset(preset: ReadingZonePreset) {
        runOnMain {
            readingZonePreset = preset
        }
    }

    fun updateFontScale(scale: Float) {
        runOnMain {
            fontScale = scale.coerceIn(0.85f, 1.25f)
        }
    }

    fun restoreInitialPillPosition(onRight: Boolean, yFraction: Float) {
        runOnMain {
            initialPillOnRight = onRight
            initialPillYFraction = yFraction.coerceIn(0.05f, 0.88f)
            val view = controlView ?: return@runOnMain
            val params = controlParams ?: return@runOnMain
            applySafePillPosition(view, params, onRight, initialPillYFraction)
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    fun onAccessibilityConnectionChanged() {
        runOnMain {
            if (translationContainer == null) return@runOnMain
            val shouldUseA11y = ScrollAcceleratorAccessibilityService.activeInstance != null
            if (shouldUseA11y != layer1UsesAccessibility) {
                detachTranslationLayer()
                attachTranslationLayer()
                syncTranslationContainerVisibility()
                Log.d("ComicLiveTranslate", "OVERLAY_REATTACHED a11y=$shouldUseA11y")
            }
        }
    }

    fun updateDiagnostics(badge: String, @Suppress("UNUSED_PARAMETER") entries: List<ScanDebugEntry>) {
        runOnMain {
            engineBadge = badge
        }
    }

    /**
     * Hard synchronous hide on Main Thread: immediately sets native View.INVISIBLE so
     * SurfaceFlinger drops the overlay layer on the very next VSync, preventing self-capture.
     */
    fun hideBubblesImmediately(): Long {
        runOnMain {
            isPeeking = false
            bubbles = emptyList()
            translationContainer?.let { view ->
                if (cropPreviewBounds == null && view.visibility != View.INVISIBLE) {
                    view.visibility = View.INVISIBLE
                    view.invalidate()
                }
            }
        }
        return SystemClock.elapsedRealtimeNanos()
    }

    fun clearBubbles() {
        hideBubblesImmediately()
    }

    fun hasVisibleBubbles(): Boolean {
        val container = translationContainer
        return bubbles.isNotEmpty() && !isPeeking && container?.visibility == View.VISIBLE
    }

    fun togglePeek(): Boolean {
        val next = !isPeeking
        runOnMain {
            isPeeking = next
            syncTranslationContainerVisibility()
            bumpInteraction()
        }
        return next
    }

    fun updateControlState(status: PillStatus, paused: Boolean) {
        runOnMain {
            pillStatus = status
            isPaused = paused
        }
    }

    fun setVisibleForOwnApp(visible: Boolean) {
        runOnMain {
            isOwnAppHidden = !visible
            if (!visible) {
                bubbles = emptyList()
                isPeeking = false
                cropPreviewBounds = null
                translationContainer?.visibility = View.INVISIBLE
            } else {
                syncTranslationContainerVisibility()
            }
            controlView?.visibility = if (visible) View.VISIBLE else View.GONE
        }
    }

    fun onDisplayChanged() {
        runOnMain {
            bubbles = emptyList()
            cropPreviewBounds = null
            syncTranslationContainerVisibility()
            clampControlToScreen()
        }
    }

    fun getControlExclusionRect(screenWidth: Int, screenHeight: Int): NormalizedRect? {
        val view = controlView ?: return null
        if (view.visibility != View.VISIBLE) return null
        val w = max(view.width, view.measuredWidth)
        val h = max(view.height, view.measuredHeight)
        if (w <= 0 || h <= 0) return null
        val params = controlParams ?: return null
        val pad = 24
        return NormalizedRect.fromPixels(
            left = params.x - pad,
            top = params.y - pad,
            right = params.x + w + pad,
            bottom = params.y + h + pad,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
        )
    }

    fun destroy() {
        runOnMain {
            mainHandler.removeCallbacks(clearCropPreviewRunnable)
            snapAnimator?.cancel()
            snapAnimator = null
            bubbles = emptyList()
            cropPreviewBounds = null
            isPeeking = false
            detachTranslationLayer()
            controlView?.let { view ->
                runCatching { windowManager.removeViewImmediate(view) }
                controlLifecycle?.destroy()
                controlView = null
                controlLifecycle = null
                controlParams = null
            }
        }
    }

    private fun syncTranslationContainerVisibility() {
        val shouldShow = !isOwnAppHidden && ((bubbles.isNotEmpty() && !isPeeking) || cropPreviewBounds != null)
        translationContainer?.visibility = if (shouldShow) View.VISIBLE else View.INVISIBLE
    }

    private fun openScanInspector() {
        runCatching {
            val intent = Intent(context, ScanInspectorActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            context.startActivity(intent)
        }.onFailure { err ->
            Log.w("ComicLiveTranslate", "Failed to launch ScanInspectorActivity: ${err.message}")
            showPillToast("Inspector unavailable")
        }
    }

    private fun detachTranslationLayer() {
        translationContainer?.let { view ->
            val wm = layer1WindowManager ?: windowManager
            runCatching { wm.removeViewImmediate(view) }
            translationLifecycle?.destroy()
            translationContainer = null
            translationLifecycle = null
            layer1WindowManager = null
            layer1UsesAccessibility = false
        }
    }

    private fun attachTranslationLayer() {
        if (translationContainer != null) {
            detachTranslationLayer()
        }

        val a11yService = ScrollAcceleratorAccessibilityService.activeInstance
        val useAccessibilityOverlay = a11yService != null
        val hostContext: Context = a11yService ?: context
        val targetWm = hostContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val container = FrameLayout(hostContext).apply {
            visibility = View.INVISIBLE
        }
        val composeView = ComposeView(hostContext).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                TranslationOverlayLayer(
                    bubbles = if (isPeeking) emptyList() else bubbles,
                    cropPreviewBounds = cropPreviewBounds,
                    fontScale = fontScale,
                    windowOffsetX = windowOffsetX,
                    windowOffsetY = windowOffsetY,
                )
            }
        }
        container.addView(
            composeView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        container.viewTreeObserver.addOnGlobalLayoutListener(
            object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    val loc = IntArray(2)
                    container.getLocationOnScreen(loc)
                    windowOffsetX = loc[0]
                    windowOffsetY = loc[1]
                }
            },
        )

        val owner = OverlayLifecycleOwner().apply { attachToView(container) }
        val windowType = if (useAccessibilityOverlay) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }
        val windowAlpha = if (useAccessibilityOverlay) {
            1.0f
        } else {
            resolveMaxUntrustedTouchAlpha()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            alpha = windowAlpha
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        targetWm.addView(container, params)
        layer1WindowManager = targetWm
        layer1UsesAccessibility = useAccessibilityOverlay
        translationContainer = container
        translationLifecycle = owner
        syncTranslationContainerVisibility()
        Log.d(
            "ComicLiveTranslate",
            "OVERLAY_ATTACHED type=${if (useAccessibilityOverlay) "ACCESSIBILITY(1.0f)" else "APPLICATION($windowAlpha)"}",
        )
    }

    private fun resolveMaxUntrustedTouchAlpha(): Float {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val inputManager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
            inputManager?.maximumObscuringOpacityForTouch?.coerceIn(0.5f, 1.0f) ?: 0.8f
        } else {
            1.0f
        }
    }

    private fun attachControlLayer() {
        if (controlView != null) return

        val composeView = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                FloatingControlPill(
                    status = pillStatus,
                    isPaused = isPaused,
                    isPeeking = isPeeking,
                    isCompact = isCompact,
                    activeLanguageTag = activeLanguage.shortTag,
                    readingZoneTag = if (readingZonePreset == ReadingZonePreset.FULLSCREEN) "Full" else "Web",
                    engineBadge = engineBadge,
                    toastMessage = pillToastMessage,
                    toastTick = pillToastTick,
                    interactionTick = interactionTick,
                    onClearToast = { pillToastMessage = null },
                    onToggleCompact = {
                        isCompact = !isCompact
                        bumpInteraction()
                    },
                    onAutoCollapse = {
                        isCompact = true
                        snapControlToNearestEdge()
                    },
                    onDrag = ::dragControlBy,
                    onDragEnd = ::snapControlToNearestEdge,
                    onIdleTimeout = ::snapControlToNearestEdge,
                    onCycleLanguage = {
                        bumpInteraction()
                        onCycleLanguage()
                    },
                    onToggleReadingZone = {
                        bumpInteraction()
                        onToggleReadingZone()
                    },
                    onForceTranslate = {
                        bumpInteraction()
                        onForceTranslate()
                    },
                    onTogglePeek = {
                        bumpInteraction()
                        onTogglePeek()
                    },
                    onClearScreen = {
                        bumpInteraction()
                        onClearScreen()
                    },
                    onOpenDebug = {
                        bumpInteraction()
                        openScanInspector()
                    },
                    onTogglePause = {
                        bumpInteraction()
                        onTogglePause()
                    },
                    onStop = onStop,
                )
            }
        }

        val owner = OverlayLifecycleOwner().apply { attachToView(composeView) }
        val density = context.resources.displayMetrics.density
        val (screenW, screenH) = currentScreenSize()
        val (minY, maxY) = safeVerticalBounds(screenH, (48 * density).roundToInt())
        val marginPx = (8 * density).roundToInt()
        val initialX = if (initialPillOnRight) {
            (screenW - (52 * density).roundToInt() - marginPx).coerceAtLeast(marginPx)
        } else {
            marginPx
        }
        val initialY = (screenH * initialPillYFraction).roundToInt().coerceIn(minY, maxY)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            alpha = 1.0f
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        windowManager.addView(composeView, params)
        controlView = composeView
        controlLifecycle = owner
        controlParams = params
    }

    private fun bumpInteraction() {
        interactionTick++
    }

    private fun dragControlBy(dx: Float, dy: Float) {
        snapAnimator?.cancel()
        val view = controlView ?: return
        val params = controlParams ?: return
        val (screenW, screenH) = currentScreenSize()
        val maxX = (screenW - view.width).coerceAtLeast(0)
        val (minY, maxY) = safeVerticalBounds(screenH, view.height)
        params.x = (params.x + dx.roundToInt()).coerceIn(0, maxX)
        params.y = (params.y + dy.roundToInt()).coerceIn(minY, maxY)
        runCatching { windowManager.updateViewLayout(view, params) }
        bumpInteraction()
    }

    private fun snapControlToNearestEdge() {
        val view = controlView ?: return
        val params = controlParams ?: return
        if (view.width <= 0) return

        val (screenW, screenH) = currentScreenSize()
        val marginPx = (8 * context.resources.displayMetrics.density).roundToInt()
        val (minY, maxY) = safeVerticalBounds(screenH, view.height)
        params.y = params.y.coerceIn(minY, maxY)

        val centerX = params.x + view.width / 2
        val onRight = centerX >= screenW / 2
        val targetX = if (!onRight) {
            marginPx
        } else {
            (screenW - view.width - marginPx).coerceAtLeast(marginPx)
        }

        val yFraction = if (screenH > 0) (params.y.toFloat() / screenH.toFloat()).coerceIn(0.05f, 0.88f) else 0.22f
        onPillPositionSaved(onRight, yFraction)

        if (params.x == targetX) {
            runCatching { windowManager.updateViewLayout(view, params) }
            return
        }
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val v = controlView ?: return@addUpdateListener
                val p = controlParams ?: return@addUpdateListener
                p.x = anim.animatedValue as Int
                runCatching { windowManager.updateViewLayout(v, p) }
            }
            start()
        }
    }

    private fun clampControlToScreen() {
        val view = controlView ?: return
        val params = controlParams ?: return
        val (screenW, screenH) = currentScreenSize()
        val maxX = (screenW - view.width).coerceAtLeast(0)
        val (minY, maxY) = safeVerticalBounds(screenH, view.height)
        params.x = params.x.coerceIn(0, maxX)
        params.y = params.y.coerceIn(minY, maxY)
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun applySafePillPosition(
        view: View,
        params: WindowManager.LayoutParams,
        onRight: Boolean,
        yFraction: Float,
    ) {
        val (screenW, screenH) = currentScreenSize()
        val density = context.resources.displayMetrics.density
        val marginPx = (8 * density).roundToInt()
        val viewW = max(view.width, (52 * density).roundToInt())
        val viewH = max(view.height, (48 * density).roundToInt())
        val (minY, maxY) = safeVerticalBounds(screenH, viewH)
        params.x = if (onRight) (screenW - viewW - marginPx).coerceAtLeast(marginPx) else marginPx
        params.y = (screenH * yFraction).roundToInt().coerceIn(minY, maxY)
    }

    private fun safeVerticalBounds(screenH: Int, viewHeightPx: Int): Pair<Int, Int> {
        val density = context.resources.displayMetrics.density
        val padPx = (12 * density).roundToInt()
        val (topInset, bottomInset) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = windowManager.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.statusBars() or
                    WindowInsets.Type.navigationBars() or
                    WindowInsets.Type.displayCutout(),
            )
            insets.top to insets.bottom
        } else {
            val statusId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
            val navId = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
            val statusH = if (statusId > 0) context.resources.getDimensionPixelSize(statusId) else 0
            val navH = if (navId > 0) context.resources.getDimensionPixelSize(navId) else 0
            statusH to navH
        }
        val minY = topInset + padPx
        val maxY = (screenH - bottomInset - padPx - viewHeightPx).coerceAtLeast(minY)
        return minY to maxY
    }

    private fun currentScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = windowManager.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}

@Composable
private fun TranslationOverlayLayer(
    bubbles: List<TranslatedBubble>,
    cropPreviewBounds: Pair<Int, Int>?,
    fontScale: Float,
    windowOffsetX: Int,
    windowOffsetY: Int,
) {
    if (bubbles.isEmpty() && cropPreviewBounds == null) return
    val density = LocalDensity.current

    Box(modifier = Modifier.fillMaxSize()) {
        bubbles.forEach { bubble ->
            val adjustedLeft = bubble.left - windowOffsetX
            val adjustedTop = bubble.top - windowOffsetY
            val widthDp = with(density) { bubble.width.toDp() }
            val heightDp = with(density) { bubble.height.toDp() }
            val shape = if (bubble.isUniformBubble) RoundedCornerShape(14.dp) else RoundedCornerShape(10.dp)
            // Enforce 100% alpha (opaque) so original text underneath can never bleed through
            val opaqueBg = Color(bubble.backgroundColor).copy(alpha = 1.0f)

            val boxModifier = if (bubble.isUniformBubble) {
                Modifier
                    .offset { IntOffset(adjustedLeft, adjustedTop) }
                    .width(widthDp)
                    .height(heightDp)
                    .clip(shape)
                    .background(opaqueBg)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            } else {
                val borderColor = if (bubble.textColor == android.graphics.Color.WHITE) {
                    Color.White.copy(alpha = 0.22f)
                } else {
                    Color.Black.copy(alpha = 0.16f)
                }
                Modifier
                    .offset { IntOffset(adjustedLeft, adjustedTop) }
                    .width(widthDp)
                    .height(heightDp)
                    .clip(shape)
                    .background(opaqueBg)
                    .border(0.5.dp, borderColor, shape)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            }

            Box(
                modifier = boxModifier,
                contentAlignment = Alignment.Center,
            ) {
                AutoFitComicText(
                    bubbleId = bubble.id,
                    text = bubble.translatedText,
                    textColor = Color(bubble.textColor),
                    estimatedLineHeightPx = bubble.estimatedLineHeightPx,
                    fontScale = fontScale,
                )
            }
        }

        cropPreviewBounds?.let { (topPx, bottomPx) ->
            Box(
                modifier = Modifier
                    .offset { IntOffset(0, topPx - windowOffsetY) }
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(Color(0xCC38BDF8)),
            )
            Box(
                modifier = Modifier
                    .offset { IntOffset(0, (bottomPx - windowOffsetY - 4).coerceAtLeast(0)) }
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(Color(0xCC38BDF8)),
            )
        }
    }
}

@Composable
private fun AutoFitComicText(
    bubbleId: String,
    text: String,
    textColor: Color,
    estimatedLineHeightPx: Int,
    fontScale: Float,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val maxWidthPx = constraints.maxWidth.coerceAtLeast(1)
        val maxHeightPx = constraints.maxHeight.coerceAtLeast(1)
        val minSp = (13f * fontScale).coerceIn(11f, 16f)
        val targetMaxSp = (with(density) { (estimatedLineHeightPx * 0.90f).toSp().value } * fontScale)
            .coerceIn(minSp + 2f, 34f)

        val fittedFontSize = remember(bubbleId, text, maxWidthPx, maxHeightPx, targetMaxSp, minSp) {
            var low = minSp
            var high = targetMaxSp
            var best = (16f * fontScale).coerceIn(minSp, targetMaxSp)

            repeat(7) {
                val mid = (low + high) * 0.5f
                val style = TextStyle(
                    fontSize = mid.sp,
                    lineHeight = (mid * 1.15f).sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                val result = textMeasurer.measure(
                    text = text,
                    style = style,
                    constraints = Constraints(maxWidth = maxWidthPx),
                )
                if (result.size.height <= maxHeightPx && !result.hasVisualOverflow) {
                    best = mid
                    low = mid
                } else {
                    high = mid
                }
            }
            best.coerceIn(minSp, 34f).sp
        }

        Text(
            text = text,
            color = textColor,
            fontSize = fittedFontSize,
            lineHeight = (fittedFontSize.value * 1.15f).sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FloatingControlPill(
    status: PillStatus,
    isPaused: Boolean,
    isPeeking: Boolean,
    isCompact: Boolean,
    activeLanguageTag: String,
    readingZoneTag: String,
    engineBadge: String,
    toastMessage: String?,
    toastTick: Int,
    interactionTick: Int,
    onClearToast: () -> Unit,
    onToggleCompact: () -> Unit,
    onAutoCollapse: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onIdleTimeout: () -> Unit,
    onCycleLanguage: () -> Unit,
    onToggleReadingZone: () -> Unit,
    onForceTranslate: () -> Unit,
    onTogglePeek: () -> Unit,
    onClearScreen: () -> Unit,
    onOpenDebug: () -> Unit,
    onTogglePause: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isDimmed by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val dragThresholdPx = remember(density) { with(density) { 16.dp.toPx() } }

    LaunchedEffect(interactionTick, isCompact) {
        isDimmed = false
        if (!isCompact) {
            delay(4000L)
            onAutoCollapse()
            isDimmed = true
        } else {
            delay(3000L)
            isDimmed = true
            onIdleTimeout()
        }
    }

    LaunchedEffect(toastTick, toastMessage) {
        if (toastMessage != null) {
            delay(1500L)
            onClearToast()
        }
    }

    val pillAlpha by animateFloatAsState(
        targetValue = if (isDimmed) 0.40f else 1f,
        animationSpec = tween(durationMillis = 240),
        label = "pill_alpha",
    )

    Column(
        modifier = modifier.alpha(pillAlpha),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xE6111827))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(24.dp))
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Isolated drag handle + status indicator: NEVER wraps action buttons!
            // Movement < 16dp registers as Tap (toggle compact/expanded); >= 16dp drags pill.
            Box(
                modifier = Modifier
                    .size(if (isCompact) 42.dp else 40.dp)
                    .clip(CircleShape)
                    .pointerInput(dragThresholdPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var isDragging = false
                            var totalDx = 0f
                            var totalDy = 0f
                            var prevPos = down.position

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.firstOrNull()
                                    ?: break
                                if (!change.pressed) {
                                    if (isDragging) {
                                        onDragEnd()
                                    } else {
                                        onToggleCompact()
                                    }
                                    break
                                }
                                val delta = change.position - prevPos
                                prevPos = change.position
                                totalDx += delta.x
                                totalDy += delta.y

                                if (!isDragging && hypot(totalDx, totalDy) >= dragThresholdPx) {
                                    isDragging = true
                                }
                                if (isDragging) {
                                    change.consume()
                                    onDrag(delta.x, delta.y)
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier.size(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (status == PillStatus.TRANSLATING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Color(0xFF38BDF8),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        val dotColor = when (status) {
                            PillStatus.PAUSED -> Color(0xFF9CA3AF)
                            PillStatus.WAITING -> Color(0xFFF59E0B)
                            PillStatus.ACTIVE -> Color(0xFF22C55E)
                            PillStatus.TRANSLATING -> Color(0xFF38BDF8)
                            PillStatus.ERROR -> Color(0xFFEF4444)
                        }
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                    }
                }
            }

            if (!isCompact) {
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1E293B))
                        .border(0.5.dp, Color(0x44FFFFFF), RoundedCornerShape(12.dp))
                        .clickable(onClick = onCycleLanguage)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = activeLanguageTag,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (readingZoneTag == "Full") Color(0xFF1E3A5F) else Color(0xFF1E293B))
                        .border(0.5.dp, Color(0x44FFFFFF), RoundedCornerShape(12.dp))
                        .clickable(onClick = onToggleReadingZone)
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = readingZoneTag,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                IconButton(
                    onClick = onForceTranslate,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = stringResource(R.string.cd_force_translate),
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = onTogglePeek,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (isPeeking) Color(0xFF2563EB) else Color.Transparent),
                ) {
                    Icon(
                        imageVector = if (isPeeking) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = stringResource(R.string.cd_toggle_peek),
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = onClearScreen,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LayersClear,
                        contentDescription = stringResource(R.string.cd_clear_screen),
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = onOpenDebug,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = stringResource(R.string.cd_debug_inspector),
                        tint = Color(0xFFCBD5E1),
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = onTogglePause,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape),
                ) {
                    Icon(
                        imageVector = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = stringResource(
                            if (isPaused) R.string.cd_resume else R.string.cd_pause,
                        ),
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = onStop,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_stop),
                        tint = Color(0xFFFCA5A5),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        if (toastMessage != null) {
            Text(
                text = toastMessage,
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xF01E293B))
                    .border(0.5.dp, Color(0x44FFFFFF), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            )
        } else if (!isCompact && engineBadge.isNotBlank()) {
            val isErrorBadge = engineBadge.startsWith("A11y Cap", ignoreCase = true) ||
                engineBadge.startsWith("Capture err", ignoreCase = true) ||
                engineBadge.startsWith("Blocked:", ignoreCase = true) ||
                engineBadge.startsWith("Pack missing", ignoreCase = true) ||
                engineBadge.startsWith("Need internet", ignoreCase = true)
            Text(
                text = engineBadge,
                color = if (isErrorBadge) Color(0xFFFCA5A5) else Color(0xFFE2E8F0),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xE6111827))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}
