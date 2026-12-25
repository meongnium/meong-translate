package com.comiclivetranslate.app.domain.ocr

import android.graphics.Bitmap
import com.comiclivetranslate.app.domain.model.OcrScript
import com.comiclivetranslate.app.domain.model.SourceLanguage

data class OcrDetectedBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val text: String,
    val estimatedLineHeight: Int,
    val confidence: Float = 1.0f,
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

interface OcrEngine {
    val label: String

    suspend fun recognize(
        bitmap: Bitmap,
        sourceLanguage: SourceLanguage,
    ): List<OcrDetectedBox>

    fun evictScript(script: OcrScript) = Unit

    fun close()
}
