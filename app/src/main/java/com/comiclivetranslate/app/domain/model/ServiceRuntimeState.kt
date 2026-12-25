package com.comiclivetranslate.app.domain.model

import androidx.compose.runtime.Immutable

enum class CaptureSessionState {
    STOPPED,
    RUNNING,
    PAUSED,
}

enum class PillStatus {
    PAUSED,
    WAITING,
    TRANSLATING,
    ACTIVE,
    ERROR,
}

@Immutable
data class ScanDebugEntry(
    val rawOcr: String,
    val sanitizedText: String = "",
    val translated: String,
)

@Immutable
data class ServiceRuntimeState(
    val sessionState: CaptureSessionState = CaptureSessionState.STOPPED,
    val pillStatus: PillStatus = PillStatus.PAUSED,
    val isTranslating: Boolean = false,
    val isPeeking: Boolean = false,
    val activeBubbleCount: Int = 0,
    val lastEngineBadge: String = "",
    val lastScanEntries: List<ScanDebugEntry> = emptyList(),
    val lastError: String? = null,
)
