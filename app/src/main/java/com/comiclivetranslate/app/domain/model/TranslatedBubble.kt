package com.comiclivetranslate.app.domain.model

import androidx.compose.runtime.Immutable

@Immutable
data class TranslatedBubble(
    val id: String,
    val originalText: String,
    val translatedText: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val backgroundColor: Int,
    val textColor: Int,
    val isVertical: Boolean,
    val isUniformBubble: Boolean = true,
    val estimatedLineHeightPx: Int = 32,
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}
