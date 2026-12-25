package com.comiclivetranslate.app.data.state

import com.comiclivetranslate.app.domain.model.CaptureSessionState
import com.comiclivetranslate.app.domain.model.PillStatus
import com.comiclivetranslate.app.domain.model.ScanDebugEntry
import com.comiclivetranslate.app.domain.model.ServiceRuntimeState
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class UserNavigationEventType {
    SCROLL,
    WINDOW_CHANGED,
    CONTENT_CHANGED,
    SYSTEM_OVERLAY_OPENED,
}

data class UserNavigationEvent(
    val type: UserNavigationEventType,
    val timestampMs: Long,
    val packageName: String? = null,
)

class ServiceStateHolder {

    private val _state = MutableStateFlow(ServiceRuntimeState())
    val state: StateFlow<ServiceRuntimeState> = _state.asStateFlow()

    private val _isAppInForeground = MutableStateFlow(false)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    private val _isAccessibilityConnected = MutableStateFlow(false)
    val isAccessibilityConnected: StateFlow<Boolean> = _isAccessibilityConnected.asStateFlow()

    private val _currentForegroundPackage = MutableStateFlow<String?>(null)
    val currentForegroundPackage: StateFlow<String?> = _currentForegroundPackage.asStateFlow()

    private val _navigationEvents = MutableSharedFlow<UserNavigationEvent>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val navigationEvents: SharedFlow<UserNavigationEvent> = _navigationEvents.asSharedFlow()

    fun setAccessibilityConnected(connected: Boolean) {
        _isAccessibilityConnected.update { connected }
    }

    fun setForegroundPackage(packageName: String?) {
        _currentForegroundPackage.update { packageName }
    }

    fun notifyUserScrollOrWindowChanged(
        type: UserNavigationEventType,
        timestampMs: Long,
        packageName: String? = null,
    ) {
        _navigationEvents.tryEmit(UserNavigationEvent(type, timestampMs, packageName))
    }

    fun setAppInForeground(inForeground: Boolean) {
        _isAppInForeground.update { inForeground }
    }

    fun setSessionState(sessionState: CaptureSessionState) {
        _state.update { current ->
            current.copy(
                sessionState = sessionState,
                pillStatus = when (sessionState) {
                    CaptureSessionState.STOPPED, CaptureSessionState.PAUSED -> PillStatus.PAUSED
                    CaptureSessionState.RUNNING -> PillStatus.WAITING
                },
                isTranslating = if (sessionState == CaptureSessionState.RUNNING) current.isTranslating else false,
                activeBubbleCount = if (sessionState == CaptureSessionState.RUNNING) current.activeBubbleCount else 0,
                lastError = if (sessionState == CaptureSessionState.RUNNING) null else current.lastError,
            )
        }
    }

    fun setPillStatus(status: PillStatus) {
        _state.update { it.copy(pillStatus = status) }
    }

    fun setTranslating(translating: Boolean) {
        _state.update {
            it.copy(
                isTranslating = translating,
                pillStatus = if (translating) PillStatus.TRANSLATING else it.pillStatus,
            )
        }
    }

    fun setPeeking(peeking: Boolean) {
        _state.update { it.copy(isPeeking = peeking) }
    }

    fun setActiveBubbleCount(count: Int) {
        _state.update { it.copy(activeBubbleCount = count, lastError = null) }
    }

    fun setLastScanDiagnostics(badge: String, entries: List<ScanDebugEntry>) {
        _state.update { it.copy(lastEngineBadge = badge, lastScanEntries = entries) }
    }

    fun setError(message: String?) {
        _state.update { it.copy(lastError = message, isTranslating = false) }
    }
}
