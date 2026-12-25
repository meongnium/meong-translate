package com.comiclivetranslate.app.domain.detector

import androidx.compose.runtime.Immutable

/**
 * Normalized [0f..1f] rectangle used to exclude UI chrome (status bar, navigation bar,
 * browser bar, floating control pill) from frame diff and OCR filtering.
 */
@Immutable
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun contains(nx: Float, ny: Float): Boolean {
        return nx >= left && nx <= right && ny >= top && ny <= bottom
    }

    companion object {
        fun fromPixels(
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            screenWidth: Int,
            screenHeight: Int,
        ): NormalizedRect {
            if (screenWidth <= 0 || screenHeight <= 0) return NormalizedRect(0f, 0f, 0f, 0f)
            return NormalizedRect(
                left = (left.toFloat() / screenWidth).coerceIn(0f, 1f),
                top = (top.toFloat() / screenHeight).coerceIn(0f, 1f),
                right = (right.toFloat() / screenWidth).coerceIn(0f, 1f),
                bottom = (bottom.toFloat() / screenHeight).coerceIn(0f, 1f),
            )
        }
    }
}
