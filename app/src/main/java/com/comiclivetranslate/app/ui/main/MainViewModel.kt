package com.comiclivetranslate.app.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.comiclivetranslate.app.AppContainer
import com.comiclivetranslate.app.data.ocr.OnnxOcrModelManager
import com.comiclivetranslate.app.data.preferences.SettingsRepository
import com.comiclivetranslate.app.data.state.ServiceStateHolder
import com.comiclivetranslate.app.data.translation.MlKitModelManager
import com.comiclivetranslate.app.data.update.UpdateChecker
import com.comiclivetranslate.app.domain.update.UpdateCheckResult
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private data class PermissionSnapshot(
    val overlayGranted: Boolean = false,
    val notificationGranted: Boolean = true,
    val accessibilityEnabled: Boolean = false,
    val ignoringBatteryOptimizations: Boolean = true,
)

class MainViewModel(
    private val settingsRepository: SettingsRepository,
    private val modelManager: MlKitModelManager,
    private val onnxModelManager: OnnxOcrModelManager,
    private val serviceStateHolder: ServiceStateHolder,
    private val updateChecker: UpdateChecker,
) : ViewModel() {

    private val permissions = MutableStateFlow(PermissionSnapshot())
    private val updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)

    private val _effects = Channel<MainUiEffect>(Channel.BUFFERED)
    val effects: Flow<MainUiEffect> = _effects.receiveAsFlow()

    val state: StateFlow<MainUiState> = combine(
        combine(
            permissions,
            serviceStateHolder.isAccessibilityConnected,
            settingsRepository.settingsFlow,
        ) { perm, a11yConnected, settings -> Triple(perm, a11yConnected, settings) },
        combine(
            modelManager.modelStates,
            onnxModelManager.scriptStates,
            serviceStateHolder.state,
            updateState,
        ) { models, onnxModels, runtime, upd -> Quad(models, onnxModels, runtime, upd) },
    ) { (perm, a11yConnected, settings), (models, onnxModels, runtime, upd) ->
        MainUiState(
            overlayPermissionGranted = perm.overlayGranted,
            notificationPermissionGranted = perm.notificationGranted,
            isAccessibilityConnected = a11yConnected,
            isAccessibilitySettingEnabled = perm.accessibilityEnabled,
            isIgnoringBatteryOptimizations = perm.ignoringBatteryOptimizations,
            compatibilityMediaProjection = settings.compatibilityMediaProjection,
            restrictToSelectedApps = settings.restrictToSelectedApps,
            allowedPackages = settings.allowedPackages,
            sourceLanguage = settings.sourceLanguage,
            ocrEngineMode = settings.ocrEngineMode,
            allModelStates = models,
            onnxScriptStates = onnxModels,
            settleDelayMs = settings.settleDelayMs,
            fontScalePercent = settings.fontScalePercent,
            readingZonePreset = settings.readingZonePreset,
            topCropPercent = settings.topCropPercent,
            bottomCropPercent = settings.bottomCropPercent,
            sessionState = runtime.sessionState,
            isTranslating = runtime.isTranslating,
            lastError = runtime.lastError,
            updateState = upd,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState(),
    )

    init {
        viewModelScope.launch {
            modelManager.refreshAllStates()
            onnxModelManager.refreshAllStates()
        }
    }

    fun onEvent(event: MainUiEvent) {
        when (event) {
            is MainUiEvent.PermissionsRefreshed -> {
                permissions.update {
                    it.copy(
                        overlayGranted = event.overlayGranted,
                        notificationGranted = event.notificationGranted,
                        accessibilityEnabled = event.accessibilityEnabled,
                        ignoringBatteryOptimizations = event.ignoringBatteryOptimizations,
                    )
                }
            }
            MainUiEvent.RequestOverlayPermission -> {
                emitEffect(MainUiEffect.LaunchOverlayPermissionSettings)
            }
            MainUiEvent.RequestNotificationPermission -> {
                emitEffect(MainUiEffect.LaunchNotificationPermissionRequest)
            }
            MainUiEvent.RequestAccessibilitySettings -> {
                emitEffect(MainUiEffect.LaunchAccessibilitySettings)
            }
            MainUiEvent.RequestBatteryOptimizationSettings -> {
                emitEffect(MainUiEffect.LaunchBatteryOptimizationSettings)
            }
            is MainUiEvent.SelectSourceLanguage -> {
                viewModelScope.launch {
                    settingsRepository.setSourceLanguage(event.language)
                    modelManager.refreshAllStates()
                }
            }
            is MainUiEvent.SelectOcrEngineMode -> {
                viewModelScope.launch {
                    settingsRepository.setOcrEngineMode(event.mode)
                    onnxModelManager.refreshAllStates()
                }
            }
            is MainUiEvent.DownloadOnnxScript -> {
                viewModelScope.launch {
                    onnxModelManager.downloadScriptPack(event.script)
                }
            }
            is MainUiEvent.DeleteOnnxScript -> {
                viewModelScope.launch {
                    onnxModelManager.deleteScriptPack(event.script)
                }
            }
            is MainUiEvent.DownloadModel -> {
                viewModelScope.launch {
                    modelManager.downloadModel(event.language)
                }
            }
            is MainUiEvent.DeleteModel -> {
                viewModelScope.launch {
                    modelManager.deleteModel(event.language)
                }
            }
            is MainUiEvent.ChangeSettleDelay -> {
                viewModelScope.launch {
                    settingsRepository.setSettleDelayMs(event.delayMs)
                }
            }
            is MainUiEvent.ChangeFontScale -> {
                viewModelScope.launch {
                    settingsRepository.setFontScalePercent(event.percent)
                }
            }
            is MainUiEvent.SelectReadingZonePreset -> {
                viewModelScope.launch {
                    settingsRepository.selectReadingZonePreset(event.preset)
                }
            }
            is MainUiEvent.ChangeTopCrop -> {
                viewModelScope.launch {
                    settingsRepository.setTopCropPercent(event.percent)
                }
            }
            is MainUiEvent.ChangeBottomCrop -> {
                viewModelScope.launch {
                    settingsRepository.setBottomCropPercent(event.percent)
                }
            }
            is MainUiEvent.ToggleCompatibilityCapture -> {
                viewModelScope.launch {
                    settingsRepository.setCompatibilityMediaProjection(event.enabled)
                }
            }
            is MainUiEvent.ToggleRestrictToSelectedApps -> {
                viewModelScope.launch {
                    settingsRepository.setRestrictToSelectedApps(event.enabled)
                }
            }
            is MainUiEvent.ToggleAllowedPackage -> {
                viewModelScope.launch {
                    settingsRepository.toggleAllowedPackage(event.packageName)
                }
            }
            MainUiEvent.CheckForUpdates -> {
                viewModelScope.launch {
                    updateState.update { UpdateUiState.Checking }
                    val result = updateChecker.checkForUpdate()
                    updateState.update {
                        when (result) {
                            is UpdateCheckResult.UpdateAvailable ->
                                UpdateUiState.Available(result.latestVersion, result.downloadUrl)
                            UpdateCheckResult.UpToDate -> UpdateUiState.UpToDate
                            UpdateCheckResult.NoReleases -> UpdateUiState.NoReleases
                            UpdateCheckResult.Offline -> UpdateUiState.Offline
                            is UpdateCheckResult.Error -> UpdateUiState.Error(result.message)
                        }
                    }
                }
            }
            is MainUiEvent.OpenDownloadUrl -> {
                emitEffect(MainUiEffect.OpenExternalUrl(event.url))
            }
            MainUiEvent.ToggleLiveTranslate -> {
                val current = state.value
                when {
                    current.isServiceActive -> emitEffect(MainUiEffect.StopLiveTranslateService)
                    !current.overlayPermissionGranted -> emitEffect(MainUiEffect.LaunchOverlayPermissionSettings)
                    current.usesAccessibilityCapture -> {
                        if (current.isAccessibilityConnected) {
                            emitEffect(MainUiEffect.StartAccessibilityCaptureService)
                        } else {
                            emitEffect(MainUiEffect.LaunchAccessibilitySettings)
                        }
                    }
                    else -> emitEffect(MainUiEffect.LaunchMediaProjectionRequest)
                }
            }
        }
    }

    private fun emitEffect(effect: MainUiEffect) {
        viewModelScope.launch { _effects.send(effect) }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return MainViewModel(
                        settingsRepository = container.settingsRepository,
                        modelManager = container.modelManager,
                        onnxModelManager = container.onnxModelManager,
                        serviceStateHolder = container.serviceStateHolder,
                        updateChecker = container.updateChecker,
                    ) as T
                }
            }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
