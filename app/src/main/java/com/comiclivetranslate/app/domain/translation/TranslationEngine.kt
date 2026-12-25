package com.comiclivetranslate.app.domain.translation

import android.graphics.Bitmap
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
        recentRenderedEnglish: List<String> = emptyList(),
    ): TranslationFrameResult

    fun evictTranslator(language: SourceLanguage)

    fun close()
}
