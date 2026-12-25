package com.comiclivetranslate.app.ui.main

import android.os.Build
import androidx.compose.runtime.Immutable
import com.comiclivetranslate.app.BuildConfig
import com.comiclivetranslate.app.data.preferences.SettingsRepository
import com.comiclivetranslate.app.domain.detector.ScreenStabilityTracker
import com.comiclivetranslate.app.domain.model.CaptureSessionState
import com.comiclivetranslate.app.domain.model.ModelDownloadState
import com.comiclivetranslate.app.domain.model.OcrEngineMode
import com.comiclivetranslate.app.domain.model.OcrScript
import com.comiclivetranslate.app.domain.model.ReadingZonePreset
import com.comiclivetranslate.app.domain.model.SourceLanguage

@Immutable
sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object UpToDate : UpdateUiState
    data class Available(val latestVersion: String, val downloadUrl: String) : UpdateUiState
    data object NoReleases : UpdateUiState
    data object Offline : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

@Immutable
data class MainUiState(
    val overlayPermissionGranted: Boolean = false,
    val notificationPermissionGranted: Boolean = true,
    val isAccessibilityConnected: Boolean = false,
    val isAccessibilitySettingEnabled: Boolean = false,
    val isIgnoringBatteryOptimizations: Boolean = true,
    val supportsAccessibilityCapture: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R,
    val compatibilityMediaProjection: Boolean = false,
    val restrictToSelectedApps: Boolean = false,
    val allowedPackages: Set<String> = emptySet(),
    val sourceLanguage: SourceLanguage = SourceLanguage.JAPANESE,
    val ocrEngineMode: OcrEngineMode = OcrEngineMode.FAST_MLKIT,
    val allModelStates: Map<SourceLanguage, ModelDownloadState> = emptyMap(),
    val onnxScriptStates: Map<OcrScript, ModelDownloadState> = emptyMap(),
    val settleDelayMs: Long = ScreenStabilityTracker.DEFAULT_SETTLE_DELAY_MS,
    val fontScalePercent: Int = SettingsRepository.DEFAULT_FONT_SCALE_PERCENT,
    val readingZonePreset: ReadingZonePreset = ReadingZonePreset.FULLSCREEN,
    val topCropPercent: Int = 0,
    val bottomCropPercent: Int = 0,
    val sessionState: CaptureSessionState = CaptureSessionState.STOPPED,
    val isTranslating: Boolean = false,
    val lastError: String? = null,
    val appVersionName: String = BuildConfig.VERSION_NAME,
    val updateState: UpdateUiState = UpdateUiState.Idle,
) {
    val isServiceActive: Boolean
        get() = sessionState != CaptureSessionState.STOPPED

    val usesAccessibilityCapture: Boolean
        get() = supportsAccessibilityCapture && !compatibilityMediaProjection

    val canStart: Boolean
        get() = overlayPermissionGranted &&
            !isServiceActive &&
            (!usesAccessibilityCapture || isAccessibilityConnected)
}

sealed interface MainUiEvent {
    data class PermissionsRefreshed(
        val overlayGranted: Boolean,
        val notificationGranted: Boolean,
        val accessibilityEnabled: Boolean,
        val ignoringBatteryOptimizations: Boolean,
    ) : MainUiEvent

    data object RequestOverlayPermission : MainUiEvent
    data object RequestNotificationPermission : MainUiEvent
    data object RequestAccessibilitySettings : MainUiEvent
    data object RequestBatteryOptimizationSettings : MainUiEvent
    data class SelectSourceLanguage(val language: SourceLanguage) : MainUiEvent
    data class SelectOcrEngineMode(val mode: OcrEngineMode) : MainUiEvent
    data class DownloadOnnxScript(val script: OcrScript) : MainUiEvent
    data class DeleteOnnxScript(val script: OcrScript) : MainUiEvent
    data class DownloadModel(val language: SourceLanguage) : MainUiEvent
    data class DeleteModel(val language: SourceLanguage) : MainUiEvent
    data class ChangeSettleDelay(val delayMs: Long) : MainUiEvent
    data class ChangeFontScale(val percent: Int) : MainUiEvent
    data class SelectReadingZonePreset(val preset: ReadingZonePreset) : MainUiEvent
    data class ChangeTopCrop(val percent: Int) : MainUiEvent
    data class ChangeBottomCrop(val percent: Int) : MainUiEvent
    data class ToggleCompatibilityCapture(val enabled: Boolean) : MainUiEvent
    data class ToggleRestrictToSelectedApps(val enabled: Boolean) : MainUiEvent
    data class ToggleAllowedPackage(val packageName: String) : MainUiEvent
    data object CheckForUpdates : MainUiEvent
    data class OpenDownloadUrl(val url: String) : MainUiEvent
    data object ToggleLiveTranslate : MainUiEvent
}

sealed interface MainUiEffect {
    data object LaunchOverlayPermissionSettings : MainUiEffect
    data object LaunchNotificationPermissionRequest : MainUiEffect
    data object LaunchAccessibilitySettings : MainUiEffect
    data object LaunchBatteryOptimizationSettings : MainUiEffect
    data object StartAccessibilityCaptureService : MainUiEffect
    data object LaunchMediaProjectionRequest : MainUiEffect
    data object StopLiveTranslateService : MainUiEffect
    data class OpenExternalUrl(val url: String) : MainUiEffect
}
