package com.comiclivetranslate.app.domain.detector

enum class TrackerAction {
    NONE,
    HIDE_OVERLAY,
    TRANSLATE,
}

enum class StabilityPhase {
    IDLE,
    MOVING,
    WAITING,
    TRANSLATED_IDLE,
    ACTIVE,
}

data class TrackerStepResult(
    val action: TrackerAction,
    val phase: StabilityPhase,
    val diffFraction: Float,
    val stableElapsedMs: Long,
)

/**
 * Event-driven screen stability state machine:
 * - Immediately emits [TrackerAction.HIDE_OVERLAY] when Reading Zone pixels move.
 * - Uses a slightly more tolerant 2.2% threshold while in [StabilityPhase.TRANSLATED_IDLE]
 *   or after user Clear ([clearUntilNextScroll]) so static screens stay at 0% CPU idle
 *   and never enter a scan-stop loop.
 * - Default settle delay is 400ms (range 200ms..1500ms).
 */
class ScreenStabilityTracker(
    initialSettleDelayMs: Long = DEFAULT_SETTLE_DELAY_MS,
    private val pixelDeltaThreshold: Int = FrameDiffCalculator.DEFAULT_PIXEL_DELTA_THRESHOLD,
    private val changedFractionThreshold: Float = FrameDiffCalculator.DEFAULT_CHANGED_FRACTION_THRESHOLD,
    private val idleChangedFractionThreshold: Float = DEFAULT_IDLE_CHANGED_FRACTION_THRESHOLD,
) {
    var settleDelayMs: Long = initialSettleDelayMs.coerceIn(MIN_SETTLE_DELAY_MS, MAX_SETTLE_DELAY_MS)
        set(value) {
            field = value.coerceIn(MIN_SETTLE_DELAY_MS, MAX_SETTLE_DELAY_MS)
        }

    private var lastSample: ByteArray? = null
    private var lastTranslatedBaseline: ByteArray? = null
    private var stableSinceMs: Long = 0L
    private var overlayVisible: Boolean = false
    private var awaitingTranslation: Boolean = false
    private var forceTranslatePending: Boolean = false
    private var inTranslatedIdle: Boolean = false
    private var clearedUntilNextScroll: Boolean = false

    fun requestForceTranslate() {
        forceTranslatePending = true
        awaitingTranslation = true
        inTranslatedIdle = false
        clearedUntilNextScroll = false
    }

    fun onFrameSample(
        sample: ByteArray,
        timestampMs: Long,
        exclusionZones: List<NormalizedRect> = emptyList(),
    ): TrackerStepResult {
        if (forceTranslatePending) {
            forceTranslatePending = false
            awaitingTranslation = false
            inTranslatedIdle = false
            clearedUntilNextScroll = false
            lastSample = sample.copyOf()
            stableSinceMs = timestampMs
            return TrackerStepResult(
                action = TrackerAction.TRANSLATE,
                phase = StabilityPhase.WAITING,
                diffFraction = 0f,
                stableElapsedMs = settleDelayMs,
            )
        }

        val previous = lastSample
        if (previous == null) {
            lastSample = sample.copyOf()
            stableSinceMs = timestampMs
            if (clearedUntilNextScroll) {
                return TrackerStepResult(
                    action = TrackerAction.NONE,
                    phase = StabilityPhase.TRANSLATED_IDLE,
                    diffFraction = 0f,
                    stableElapsedMs = 0L,
                )
            }
            awaitingTranslation = true
            return TrackerStepResult(
                action = TrackerAction.NONE,
                phase = StabilityPhase.WAITING,
                diffFraction = 0f,
                stableElapsedMs = 0L,
            )
        }

        val diff = FrameDiffCalculator.computeChangedPixelFraction(
            previous = previous,
            current = sample,
            pixelDeltaThreshold = pixelDeltaThreshold,
            exclusionZones = exclusionZones,
        )

        val activeThreshold = if (inTranslatedIdle || clearedUntilNextScroll) {
            idleChangedFractionThreshold
        } else {
            changedFractionThreshold
        }

        if (diff >= activeThreshold) {
            lastSample = sample.copyOf()
            stableSinceMs = timestampMs
            awaitingTranslation = true
            inTranslatedIdle = false
            clearedUntilNextScroll = false
            val action = if (overlayVisible) {
                overlayVisible = false
                TrackerAction.HIDE_OVERLAY
            } else {
                TrackerAction.NONE
            }
            return TrackerStepResult(
                action = action,
                phase = StabilityPhase.MOVING,
                diffFraction = diff,
                stableElapsedMs = 0L,
            )
        }

        val elapsed = (timestampMs - stableSinceMs).coerceAtLeast(0L)

        // Stay completely idle (0% CPU, zero re-scan) while settled on post-overlay or user-cleared screen
        if (inTranslatedIdle || clearedUntilNextScroll) {
            return TrackerStepResult(
                action = TrackerAction.NONE,
                phase = StabilityPhase.TRANSLATED_IDLE,
                diffFraction = diff,
                stableElapsedMs = elapsed,
            )
        }

        if (awaitingTranslation && elapsed >= settleDelayMs) {
            awaitingTranslation = false
            if (isDifferentFromBaseline(sample, exclusionZones)) {
                return TrackerStepResult(
                    action = TrackerAction.TRANSLATE,
                    phase = StabilityPhase.WAITING,
                    diffFraction = diff,
                    stableElapsedMs = elapsed,
                )
            }
        }

        val phase = if (awaitingTranslation) StabilityPhase.WAITING else StabilityPhase.ACTIVE
        return TrackerStepResult(
            action = TrackerAction.NONE,
            phase = phase,
            diffFraction = diff,
            stableElapsedMs = elapsed,
        )
    }

    /**
     * Called by the one-shot settle coroutine after [settleDelayMs] of silence from
     * OnImageAvailableListener. Returns true if the screen should be translated now.
     */
    fun isReadyToTranslate(
        currentSample: ByteArray,
        exclusionZones: List<NormalizedRect> = emptyList(),
    ): Boolean {
        if (forceTranslatePending) {
            forceTranslatePending = false
            awaitingTranslation = false
            inTranslatedIdle = false
            clearedUntilNextScroll = false
            return true
        }
        if (clearedUntilNextScroll || inTranslatedIdle || !awaitingTranslation) return false
        awaitingTranslation = false
        return isDifferentFromBaseline(currentSample, exclusionZones)
    }

    private fun isDifferentFromBaseline(
        sample: ByteArray,
        exclusionZones: List<NormalizedRect>,
    ): Boolean {
        val baseline = lastTranslatedBaseline ?: return true
        return FrameDiffCalculator.isDifferent(
            previous = baseline,
            current = sample,
            pixelDeltaThreshold = pixelDeltaThreshold,
            changedFractionThreshold = changedFractionThreshold,
            exclusionZones = exclusionZones,
        )
    }

    fun onTranslationRendered(postOverlayBaseline: ByteArray) {
        val copy = postOverlayBaseline.copyOf()
        lastSample = copy
        lastTranslatedBaseline = copy.copyOf()
        overlayVisible = true
        inTranslatedIdle = true
        clearedUntilNextScroll = false
        awaitingTranslation = false
        forceTranslatePending = false
    }

    fun onEmptyPanelSettled(baseline: ByteArray) {
        val copy = baseline.copyOf()
        lastSample = copy
        lastTranslatedBaseline = copy.copyOf()
        overlayVisible = false
        inTranslatedIdle = true
        clearedUntilNextScroll = false
        awaitingTranslation = false
        forceTranslatePending = false
    }

    fun clearUntilNextScroll(currentBaseline: ByteArray? = null) {
        overlayVisible = false
        clearedUntilNextScroll = true
        inTranslatedIdle = false
        awaitingTranslation = false
        forceTranslatePending = false
        if (currentBaseline != null) {
            val copy = currentBaseline.copyOf()
            lastSample = copy
            lastTranslatedBaseline = copy.copyOf()
        }
    }

    fun onOverlayCleared() {
        clearUntilNextScroll()
    }

    fun reset() {
        lastSample = null
        lastTranslatedBaseline = null
        stableSinceMs = 0L
        overlayVisible = false
        awaitingTranslation = false
        forceTranslatePending = false
        inTranslatedIdle = false
        clearedUntilNextScroll = false
    }

    companion object {
        const val MIN_SETTLE_DELAY_MS: Long = 200L
        const val MAX_SETTLE_DELAY_MS: Long = 1500L
        const val DEFAULT_SETTLE_DELAY_MS: Long = 400L
        const val DEFAULT_IDLE_CHANGED_FRACTION_THRESHOLD: Float = 0.022f
    }
}
