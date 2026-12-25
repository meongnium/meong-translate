package com.comiclivetranslate.app.domain.detector

/**
 * Pure-Kotlin guard for AccessibilityService.takeScreenshot():
 * 1. Enforces >= 350ms minimum interval between attempts (safe margin over AOSP 333ms cap)
 *    to avoid ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT.
 * 2. Zero-Redundant-OCR Guard: compares 64x64 luma of the new clean screenshot against
 *    the last translated clean screenshot; if diff < 1.5%, skips OCR and restores cached bubbles in 0ms.
 */
class AccessibilityScreenshotGuard(
    private val minIntervalMs: Long = MIN_INTERVAL_MS,
    private val redundantDiffThreshold: Float = ZERO_REDUNDANT_DIFF_THRESHOLD,
) {
    private var lastAttemptMs: Long = Long.MIN_VALUE / 2
    private var lastCleanLuma: ByteArray? = null

    @Synchronized
    fun computeWaitMs(nowMs: Long): Long {
        val elapsed = nowMs - lastAttemptMs
        if (elapsed >= minIntervalMs) return 0L
        return (minIntervalMs - elapsed).coerceAtLeast(0L)
    }

    @Synchronized
    fun recordAttempt(nowMs: Long) {
        lastAttemptMs = nowMs
    }

    @Synchronized
    fun isRedundantCleanFrame(
        sample: ByteArray,
        exclusionZones: List<NormalizedRect> = emptyList(),
    ): Boolean {
        val previous = lastCleanLuma ?: return false
        val diff = FrameDiffCalculator.computeChangedPixelFraction(
            previous = previous,
            current = sample,
            exclusionZones = exclusionZones,
        )
        return diff < redundantDiffThreshold
    }

    @Synchronized
    fun recordCleanFrame(sample: ByteArray) {
        lastCleanLuma = sample.copyOf()
    }

    /**
     * Clears the last clean luma baseline (e.g. on app switch) WITHOUT resetting [lastAttemptMs]
     * so AOSP's 333ms screenshot rate-limit is never violated.
     */
    @Synchronized
    fun clearLastCleanFrame() {
        lastCleanLuma = null
    }

    companion object {
        const val MIN_INTERVAL_MS: Long = 350L
        const val RETRY_DELAY_MS: Long = 360L
        const val ZERO_REDUNDANT_DIFF_THRESHOLD: Float = 0.015f
    }
}
