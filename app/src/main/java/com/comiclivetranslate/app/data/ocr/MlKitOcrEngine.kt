package com.comiclivetranslate.app.data.ocr

import android.graphics.Bitmap
import com.comiclivetranslate.app.domain.model.OcrScript
import com.comiclivetranslate.app.domain.model.SourceLanguage
import com.comiclivetranslate.app.domain.ocr.OcrDetectedBox
import com.comiclivetranslate.app.domain.ocr.OcrEngine
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ConcurrentHashMap

/**
 * Fast built-in ML Kit Text Recognition v2 engine with warm recognizer pool per OcrScript.
 */
class MlKitOcrEngine : OcrEngine {

    override val label: String = "Fast OCR"

    private val recognizers = ConcurrentHashMap<OcrScript, TextRecognizer>()

    override suspend fun recognize(
        bitmap: Bitmap,
        sourceLanguage: SourceLanguage,
    ): List<OcrDetectedBox> {
        val recognizer = getRecognizer(sourceLanguage.ocrScript)
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        val visionText = recognizer.process(inputImage).await()

        return visionText.textBlocks.mapNotNull { block ->
            val rect = block.boundingBox ?: return@mapNotNull null
            val text = block.text.trim()
            if (text.isEmpty()) return@mapNotNull null

            val lineCount = block.lines.size.coerceAtLeast(1)
            val estimatedLineHeight = if (sourceLanguage == SourceLanguage.JAPANESE && rect.height() > rect.width()) {
                (rect.width() / lineCount).coerceAtLeast(16)
            } else {
                (rect.height() / lineCount).coerceAtLeast(16)
            }

            OcrDetectedBox(
                left = rect.left,
                top = rect.top,
                right = rect.right,
                bottom = rect.bottom,
                text = text,
                estimatedLineHeight = estimatedLineHeight,
                confidence = 1.0f,
            )
        }
    }

    private fun getRecognizer(script: OcrScript): TextRecognizer {
        return recognizers.getOrPut(script) {
            when (script) {
                OcrScript.JAPANESE ->
                    TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                OcrScript.KOREAN ->
                    TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
                OcrScript.LATIN ->
                    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            }
        }
    }

    override fun close() {
        recognizers.values.forEach { runCatching { it.close() } }
        recognizers.clear()
    }
}
