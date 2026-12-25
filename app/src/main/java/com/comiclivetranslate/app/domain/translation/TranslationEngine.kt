package com.comiclivetranslate.app.domain.translation

import android.graphics.Bitmap
import com.comiclivetranslate.app.domain.model.OcrEngineMode
import com.comiclivetranslate.app.domain.model.OcrScript
import com.comiclivetranslate.app.domain.model.ScanDebugEntry
import com.comiclivetranslate.app.domain.model.SourceLanguage
import com.comiclivetranslate.app.domain.model.TranslatedBubble

data class TranslationFrameResult(
    val bubbles: List<TranslatedBubble>,
    val engineBadge: String,
    val debugEntries: List<ScanDebugEntry>,
)

interface TranslationEngine {
    suspend fun translateFrame(
        bitmap: Bitmap,
        sourceLanguage: SourceLanguage,
        ocrEngineMode: OcrEngineMode = OcrEngineMode.FAST_MLKIT,
        recentRenderedEnglish: List<String> = emptyList(),
    ): TranslationFrameResult

    fun evictTranslator(language: SourceLanguage)

    fun evictOcrScript(script: OcrScript) = Unit

    fun close()
}
