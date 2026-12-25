package com.comiclivetranslate.app.domain.detector

import kotlin.math.abs

object FrameDiffCalculator {

    const val SAMPLE_SIZE: Int = 64
    const val SAMPLE_BYTE_COUNT: Int = SAMPLE_SIZE * SAMPLE_SIZE
    const val DEFAULT_PIXEL_DELTA_THRESHOLD: Int = 16
    const val DEFAULT_CHANGED_FRACTION_THRESHOLD: Float = 0.015f

    /**
     * Computes the fraction [0f..1f] of sampled 64x64 luma pixels (outside [exclusionZones])
     * whose intensity differs by more than [pixelDeltaThreshold] (in 0..255 unsigned scale).
     */
    fun computeChangedPixelFraction(
        previous: ByteArray,
        current: ByteArray,
        pixelDeltaThreshold: Int = DEFAULT_PIXEL_DELTA_THRESHOLD,
        exclusionZones: List<NormalizedRect> = emptyList(),
    ): Float {
        if (previous.size != current.size || previous.size != SAMPLE_BYTE_COUNT) return 1f

        var comparedCount = 0
        var changedCount = 0
        val hasExclusions = exclusionZones.isNotEmpty()

        for (sy in 0 until SAMPLE_SIZE) {
            val ny = (sy + 0.5f) / SAMPLE_SIZE
            val rowStart = sy * SAMPLE_SIZE
            for (sx in 0 until SAMPLE_SIZE) {
                if (hasExclusions) {
                    val nx = (sx + 0.5f) / SAMPLE_SIZE
                    if (isExcluded(nx, ny, exclusionZones)) continue
                }
                comparedCount++
                val idx = rowStart + sx
                val prevLuma = previous[idx].toInt() and 0xFF
                val currLuma = current[idx].toInt() and 0xFF
                if (abs(currLuma - prevLuma) > pixelDeltaThreshold) {
                    changedCount++
                }
            }
        }

        if (comparedCount == 0) return 0f
        return changedCount.toFloat() / comparedCount.toFloat()
    }

    fun isDifferent(
        previous: ByteArray,
        current: ByteArray,
        pixelDeltaThreshold: Int = DEFAULT_PIXEL_DELTA_THRESHOLD,
        changedFractionThreshold: Float = DEFAULT_CHANGED_FRACTION_THRESHOLD,
        exclusionZones: List<NormalizedRect> = emptyList(),
    ): Boolean {
        return computeChangedPixelFraction(
            previous = previous,
            current = current,
            pixelDeltaThreshold = pixelDeltaThreshold,
            exclusionZones = exclusionZones,
        ) >= changedFractionThreshold
    }

    fun isBlackSecureScreen(
        sample: ByteArray,
        exclusionZones: List<NormalizedRect> = emptyList(),
        blackFractionThreshold: Float = 0.98f,
    ): Boolean {
        if (sample.size != SAMPLE_BYTE_COUNT) return false
        var comparedCount = 0
        var blackCount = 0
        val hasExclusions = exclusionZones.isNotEmpty()

        for (sy in 0 until SAMPLE_SIZE) {
            val ny = (sy + 0.5f) / SAMPLE_SIZE
            val rowStart = sy * SAMPLE_SIZE
            for (sx in 0 until SAMPLE_SIZE) {
                if (hasExclusions) {
                    val nx = (sx + 0.5f) / SAMPLE_SIZE
                    if (isExcluded(nx, ny, exclusionZones)) continue
                }
                comparedCount++
                val luma = sample[rowStart + sx].toInt() and 0xFF
                if (luma == 0) blackCount++
            }
        }
        if (comparedCount == 0) return false
        return (blackCount.toFloat() / comparedCount.toFloat()) >= blackFractionThreshold
    }

    private fun isExcluded(nx: Float, ny: Float, zones: List<NormalizedRect>): Boolean {
        for (i in zones.indices) {
            if (zones[i].contains(nx, ny)) return true
        }
        return false
    }
}
