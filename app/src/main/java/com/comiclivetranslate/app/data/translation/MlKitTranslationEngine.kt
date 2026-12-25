package com.comiclivetranslate.app.data.translation

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.comiclivetranslate.app.domain.filtering.OcrTextSanitizer
import com.comiclivetranslate.app.domain.filtering.ScriptTextFilter
import com.comiclivetranslate.app.domain.filtering.SelfEchoGuard
import com.comiclivetranslate.app.domain.filtering.SpanishTextNormalizer
import com.comiclivetranslate.app.domain.grouping.RawTextBox
import com.comiclivetranslate.app.domain.grouping.TextBlockGrouper
import com.comiclivetranslate.app.domain.model.OcrScript
import com.comiclivetranslate.app.domain.model.ScanDebugEntry
import com.comiclivetranslate.app.domain.model.SourceLanguage
import com.comiclivetranslate.app.domain.model.TranslatedBubble
import com.comiclivetranslate.app.domain.translation.TranslationCache
import com.comiclivetranslate.app.domain.translation.TranslationEngine
import com.comiclivetranslate.app.domain.translation.TranslationFrameResult
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 100% Offline-First ML Kit v2 OCR + On-Device Translation Engine with:
 * - Warm Engine Pool: 1 TextRecognizer per OcrScript (LATIN/KOREAN/JAPANESE) + LRU pool of max 3
 *   active Translators so hot-swapping languages (ES <-> KR, ES <-> PT) is instantaneous.
 * - 300-entry per-language LRU TranslationCache ("Cache • 0ms").
 * - Latin OCR sanitization, hyphenated line joining, vertical watermark rejection, and ALL-CAPS normalization.
 */
class MlKitTranslationEngine(
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val cache: TranslationCache = TranslationCache(),
) : TranslationEngine {

    private val recognizers = ConcurrentHashMap<OcrScript, TextRecognizer>()
    private val translatorPoolLock = Any()
    private val translatorPool = object : LinkedHashMap<SourceLanguage, Translator>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SourceLanguage, Translator>?): Boolean {
            if (size > MAX_WARM_TRANSLATORS && eldest != null) {
                runCatching { eldest.value.close() }
                return true
            }
            return false
        }
    }

    override suspend fun translateFrame(
        bitmap: Bitmap,
        sourceLanguage: SourceLanguage,
        recentRenderedEnglish: List<String>,
    ): TranslationFrameResult = withContext(defaultDispatcher) {
        val startMs = SystemClock.elapsedRealtime()
        val recognizer = getRecognizer(sourceLanguage.ocrScript)
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        val visionText = recognizer.process(inputImage).await()

        ensureActive()

        val rawCount = visionText.textBlocks.size
        val filteredBoxes = visionText.textBlocks.mapNotNull { block ->
            val rect = block.boundingBox ?: return@mapNotNull null
            val text = block.text.trim()
            if (SelfEchoGuard.isSelfEcho(text, recentRenderedEnglish)) return@mapNotNull null
            if (!ScriptTextFilter.shouldTranslate(
                    rawText = text,
                    sourceLanguage = sourceLanguage,
                    boxLeft = rect.left,
                    boxTop = rect.top,
                    boxRight = rect.right,
                    boxBottom = rect.bottom,
                    frameWidth = bitmap.width,
                )
            ) {
                return@mapNotNull null
            }

            val lineCount = block.lines.size.coerceAtLeast(1)
            val estimatedLineHeight = if (sourceLanguage == SourceLanguage.JAPANESE && rect.height() > rect.width()) {
                (rect.width() / lineCount).coerceAtLeast(16)
            } else {
                (rect.height() / lineCount).coerceAtLeast(16)
            }

            RawTextBox(
                left = rect.left,
                top = rect.top,
                right = rect.right,
                bottom = rect.bottom,
                text = text,
                estimatedLineHeight = estimatedLineHeight,
            )
        }

        if (filteredBoxes.isEmpty()) {
            val elapsed = SystemClock.elapsedRealtime() - startMs
            Log.d(TAG, "OCR_FOUND_N raw=$rawCount filtered=0 clusters=0 lang=${sourceLanguage.code}")
            return@withContext TranslationFrameResult(
                bubbles = emptyList(),
                engineBadge = "Offline • ${formatLatency(elapsed)}",
                debugEntries = emptyList(),
            )
        }

        val barrierChecker = BitmapVisualBarrierChecker(bitmap)
        val clusters = TextBlockGrouper.group(
            boxes = filteredBoxes,
            sourceLanguage = sourceLanguage,
            frameWidth = bitmap.width,
            frameHeight = bitmap.height,
            barrierChecker = barrierChecker,
        ).filter {
            !SelfEchoGuard.isSelfEcho(it.combinedText, recentRenderedEnglish) &&
                ScriptTextFilter.shouldTranslate(
                    rawText = it.combinedText,
                    sourceLanguage = sourceLanguage,
                    boxLeft = it.left,
                    boxTop = it.top,
                    boxRight = it.right,
                    boxBottom = it.bottom,
                    frameWidth = bitmap.width,
                )
        }

        Log.d(
            TAG,
            "OCR_FOUND_N raw=$rawCount filtered=${filteredBoxes.size} clusters=${clusters.size} lang=${sourceLanguage.code}",
        )
        if (clusters.isEmpty()) {
            val elapsed = SystemClock.elapsedRealtime() - startMs
            return@withContext TranslationFrameResult(emptyList(), "Offline • ${formatLatency(elapsed)}", emptyList())
        }

        val preparedTexts = clusters.map { cluster ->
            val sanitized = OcrTextSanitizer.sanitize(cluster.combinedText, sourceLanguage)
            if (sourceLanguage.isLatinScript) {
                SpanishTextNormalizer.normalizeForTextTranslation(sanitized, sourceLanguage)
            } else {
                sanitized
            }
        }

        val translatedTexts = arrayOfNulls<String>(clusters.size)
        val missingIndices = ArrayList<Int>()
        for (i in preparedTexts.indices) {
            val cached = cache.get(sourceLanguage, preparedTexts[i])
            if (cached != null) {
                translatedTexts[i] = cached
            } else {
                missingIndices.add(i)
            }
        }

        if (missingIndices.isNotEmpty()) {
            val translator = getTranslator(sourceLanguage)
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            for (idx in missingIndices) {
                ensureActive()
                val input = preparedTexts[idx]
                val translated = try {
                    translator.translate(input).await().trim()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }
                translatedTexts[idx] = translated
                if (translated.isNotBlank()) {
                    cache.put(sourceLanguage, input, translated)
                }
            }
        }

        val results = ArrayList<TranslatedBubble>(clusters.size)
        val debugEntries = ArrayList<ScanDebugEntry>(clusters.size)

        clusters.forEachIndexed { index, cluster ->
            val translated = translatedTexts[index].orEmpty().trim()
            if (translated.isNotBlank()) {
                val colors = BubbleColorSampler.sample(
                    bitmap = bitmap,
                    left = cluster.left,
                    top = cluster.top,
                    right = cluster.right,
                    bottom = cluster.bottom,
                )
                results.add(
                    TranslatedBubble(
                        id = "${index}_${cluster.left}_${cluster.top}",
                        originalText = preparedTexts[index],
                        translatedText = translated,
                        left = cluster.left,
                        top = cluster.top,
                        right = cluster.right,
                        bottom = cluster.bottom,
                        backgroundColor = colors.backgroundColor,
                        textColor = colors.textColor,
                        isVertical = cluster.isVertical,
                        isUniformBubble = colors.isUniformBubble,
                        estimatedLineHeightPx = cluster.estimatedLineHeight,
                    ),
                )
                debugEntries.add(
                    ScanDebugEntry(
                        rawOcr = preparedTexts[index],
                        translated = translated,
                    ),
                )
            }
        }

        val elapsedMs = SystemClock.elapsedRealtime() - startMs
        val badge = if (missingIndices.isEmpty() && results.isNotEmpty()) {
            "Cache • 0ms"
        } else {
            "Offline • ${formatLatency(elapsedMs)}"
        }

        Log.d(TAG, "TRANSLATED_N count=${results.size} badge=$badge")
        TranslationFrameResult(
            bubbles = results,
            engineBadge = badge,
            debugEntries = debugEntries,
        )
    }

    override fun evictTranslator(language: SourceLanguage) {
        synchronized(translatorPoolLock) {
            translatorPool.remove(language)?.let { runCatching { it.close() } }
        }
    }

    private fun formatLatency(ms: Long): String {
        return if (ms >= 1000L) {
            String.format("%.1fs", ms / 1000f)
        } else {
            "${ms}ms"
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

    private fun getTranslator(language: SourceLanguage): Translator = synchronized(translatorPoolLock) {
        translatorPool.getOrPut(language) {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(language.mlKitCode)
                .setTargetLanguage(TranslateLanguage.ENGLISH)
                .build()
            Translation.getClient(options)
        }
    }

    override fun close() {
        recognizers.values.forEach { runCatching { it.close() } }
        recognizers.clear()
        synchronized(translatorPoolLock) {
            translatorPool.values.forEach { runCatching { it.close() } }
            translatorPool.clear()
        }
        cache.clear()
    }

    companion object {
        private const val TAG = "ComicLiveTranslate"
        private const val MAX_WARM_TRANSLATORS = 3
    }
}
