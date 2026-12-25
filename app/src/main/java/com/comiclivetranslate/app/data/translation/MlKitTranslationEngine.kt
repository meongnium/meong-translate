package com.comiclivetranslate.app.data.translation

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.comiclivetranslate.app.data.ocr.MlKitOcrEngine
import com.comiclivetranslate.app.data.ocr.OnnxOcrModelManager
import com.comiclivetranslate.app.data.ocr.OnnxPpOcrEngine
import com.comiclivetranslate.app.domain.filtering.OcrTextSanitizer
import com.comiclivetranslate.app.domain.filtering.ScriptTextFilter
import com.comiclivetranslate.app.domain.filtering.SelfEchoGuard
import com.comiclivetranslate.app.domain.filtering.SpanishTextNormalizer
import com.comiclivetranslate.app.domain.grouping.RawTextBox
import com.comiclivetranslate.app.domain.grouping.TextBlockGrouper
import com.comiclivetranslate.app.domain.model.OcrEngineMode
import com.comiclivetranslate.app.domain.model.OcrScript
import com.comiclivetranslate.app.domain.model.ScanDebugEntry
import com.comiclivetranslate.app.domain.model.SourceLanguage
import com.comiclivetranslate.app.domain.model.TranslatedBubble
import com.comiclivetranslate.app.domain.ocr.OcrEngine
import com.comiclivetranslate.app.domain.ocr.OnnxOcrPostProcessor
import com.comiclivetranslate.app.domain.translation.TranslationCache
import com.comiclivetranslate.app.domain.translation.TranslationEngine
import com.comiclivetranslate.app.domain.translation.TranslationFrameResult
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * 100% Offline-First Translation Pipeline supporting dual local OCR engines:
 * - Fast OCR: Built-in ML Kit Text Recognition v2 (zero extra downloads)
 * - Sharp OCR: ONNX Runtime PP-OCRv5 Mobile (per-script download, automatic fallback to Fast OCR)
 * Plus bounded parallel translation (Semaphore(4)) & 300-entry LRU cache for dense 6–20+ bubble panels.
 */
class MlKitTranslationEngine(
    private val onnxModelManager: OnnxOcrModelManager? = null,
    private val fastOcrEngine: OcrEngine = MlKitOcrEngine(),
    private val sharpOcrEngine: OcrEngine? = onnxModelManager?.let { OnnxPpOcrEngine(it) },
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val cache: TranslationCache = TranslationCache(),
) : TranslationEngine {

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
        ocrEngineMode: OcrEngineMode,
        recentRenderedEnglish: List<String>,
    ): TranslationFrameResult = withContext(defaultDispatcher) {
        val startMs = SystemClock.elapsedRealtime()
        val useSharp = ocrEngineMode == OcrEngineMode.SHARP_ONNX &&
            sharpOcrEngine != null &&
            onnxModelManager?.isScriptReady(sourceLanguage.ocrScript) == true

        val activeOcr: OcrEngine = if (useSharp) sharpOcrEngine!! else fastOcrEngine
        val engineDisplayLabel = if (useSharp) "Sharp OCR (ONNX)" else "Fast OCR (ML Kit)"
        val detectedBoxes = activeOcr.recognize(bitmap, sourceLanguage)

        ensureActive()

        val rawCount = detectedBoxes.size
        val filteredBoxes = detectedBoxes.mapNotNull { box ->
            if (box.height < OnnxOcrPostProcessor.DEFAULT_MIN_BOX_HEIGHT_PX &&
                box.width < OnnxOcrPostProcessor.DEFAULT_MIN_BOX_HEIGHT_PX
            ) {
                return@mapNotNull null
            }
            if (SelfEchoGuard.isSelfEcho(box.text, recentRenderedEnglish)) return@mapNotNull null
            if (!ScriptTextFilter.shouldTranslate(
                    rawText = box.text,
                    sourceLanguage = sourceLanguage,
                    boxLeft = box.left,
                    boxTop = box.top,
                    boxRight = box.right,
                    boxBottom = box.bottom,
                    frameWidth = bitmap.width,
                )
            ) {
                return@mapNotNull null
            }

            RawTextBox(
                left = box.left,
                top = box.top,
                right = box.right,
                bottom = box.bottom,
                text = box.text,
                estimatedLineHeight = box.estimatedLineHeight,
            )
        }

        if (filteredBoxes.isEmpty()) {
            val elapsed = SystemClock.elapsedRealtime() - startMs
            Log.d(TAG, "OCR_FOUND_N engine=${activeOcr.label} raw=$rawCount filtered=0 clusters=0 lang=${sourceLanguage.code}")
            return@withContext TranslationFrameResult(
                bubbles = emptyList(),
                engineBadge = "$engineDisplayLabel • ${formatLatency(elapsed)}",
                debugEntries = emptyList(),
            )
        }

        val barrierChecker = BitmapVisualBarrierChecker(bitmap)
        var clusters = TextBlockGrouper.group(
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

        // Dense-page cap guard: prioritize top 24 largest bubbles in reading order
        if (clusters.size > OnnxOcrPostProcessor.DEFAULT_MAX_BUBBLES_PER_FRAME) {
            clusters = clusters
                .sortedByDescending { (it.right - it.left).toLong() * (it.bottom - it.top).toLong() }
                .take(OnnxOcrPostProcessor.DEFAULT_MAX_BUBBLES_PER_FRAME)
                .sortedWith(compareBy({ it.top }, { it.left }))
        }

        Log.d(
            TAG,
            "OCR_FOUND_N engine=${activeOcr.label} raw=$rawCount filtered=${filteredBoxes.size} clusters=${clusters.size} lang=${sourceLanguage.code}",
        )
        if (clusters.isEmpty()) {
            val elapsed = SystemClock.elapsedRealtime() - startMs
            return@withContext TranslationFrameResult(emptyList(), "$engineDisplayLabel • ${formatLatency(elapsed)}", emptyList())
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

        // Bounded parallel translation (4 permits) for smooth 6-20+ bubble pages + instant cancellation
        if (missingIndices.isNotEmpty()) {
            val translator = getTranslator(sourceLanguage)
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            val semaphore = Semaphore(permits = TRANSLATE_PARALLELISM)
            val pairs = coroutineScope {
                missingIndices.map { idx ->
                    async {
                        semaphore.withPermit {
                            ensureActive()
                            val input = preparedTexts[idx]
                            val translated = try {
                                translator.translate(input).await().trim()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                ""
                            }
                            idx to translated
                        }
                    }
                }.awaitAll()
            }
            for ((idx, translated) in pairs) {
                translatedTexts[idx] = translated
                if (translated.isNotBlank()) {
                    cache.put(sourceLanguage, preparedTexts[idx], translated)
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
                        rawOcr = cluster.combinedText,
                        sanitizedText = preparedTexts[index],
                        translated = translated,
                    ),
                )
            }
        }

        val elapsedMs = SystemClock.elapsedRealtime() - startMs
        val badge = if (missingIndices.isEmpty() && results.isNotEmpty()) {
            "Cache • 0ms"
        } else {
            "$engineDisplayLabel • ${formatLatency(elapsedMs)}"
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

    override fun evictOcrScript(script: OcrScript) {
        sharpOcrEngine?.evictScript(script)
    }

    private fun formatLatency(ms: Long): String {
        return if (ms >= 1000L) {
            String.format("%.1fs", ms / 1000f)
        } else {
            "${ms}ms"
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
        fastOcrEngine.close()
        sharpOcrEngine?.close()
        synchronized(translatorPoolLock) {
            translatorPool.values.forEach { runCatching { it.close() } }
            translatorPool.clear()
        }
        cache.clear()
    }

    companion object {
        private const val TAG = "ComicLiveTranslate"
        private const val MAX_WARM_TRANSLATORS = 3
        private const val TRANSLATE_PARALLELISM = 4
    }
}
