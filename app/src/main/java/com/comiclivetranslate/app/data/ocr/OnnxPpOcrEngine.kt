package com.comiclivetranslate.app.data.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.util.Log
import com.comiclivetranslate.app.domain.model.OcrScript
import com.comiclivetranslate.app.domain.model.SourceLanguage
import com.comiclivetranslate.app.domain.ocr.OcrDetectedBox
import com.comiclivetranslate.app.domain.ocr.OcrEngine
import com.comiclivetranslate.app.domain.ocr.OnnxOcrPostProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Sharp OCR engine powered by ONNX Runtime Android + PP-OCRv5 Mobile.
 * Tuned for mid-range ARM64 big.LITTLE phones (e.g. Infinix Hot 60 Pro / Helio):
 * - OptLevel.ALL_OPT + XNNPACK (when available)
 * - intraOpNumThreads = min(4, max(2, cores / 2)), interOpNumThreads = 1
 * - Detector input resized to <= 960px (multiple of 32); Recognizer height = 48px
 * - Bounded parallel recognition (Semaphore(3)) with strict OnnxTensor.close() & Bitmap.recycle().
 */
class OnnxPpOcrEngine(
    private val modelManager: OnnxOcrModelManager,
) : OcrEngine {

    override val label: String = "Sharp OCR"

    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val sessionLock = Any()
    private var detSession: OrtSession? = null
    private val recSessions = ConcurrentHashMap<OcrScript, OrtSession>()
    private val dictionaries = ConcurrentHashMap<OcrScript, List<String>>()

    override suspend fun recognize(
        bitmap: Bitmap,
        sourceLanguage: SourceLanguage,
    ): List<OcrDetectedBox> = withContext(Dispatchers.Default) {
        val script = sourceLanguage.ocrScript
        if (!modelManager.isScriptReady(script)) return@withContext emptyList()

        val det = getOrCreateDetSession() ?: return@withContext emptyList()
        val rec = getOrCreateRecSession(script) ?: return@withContext emptyList()
        val dict = getOrLoadDictionary(script)
        if (dict.isEmpty()) return@withContext emptyList()

        // 1. Run DBNet text detection once for the whole screen
        val detectedBoxes = runDetection(det, bitmap)
        if (detectedBoxes.isEmpty()) return@withContext emptyList()

        ensureActive()

        // 2. Run line recognition with bounded parallelism (3 workers) for dense panels
        val semaphore = Semaphore(permits = RECOGNITION_PARALLELISM)
        val recognized = coroutineScope {
            detectedBoxes.map { box ->
                async {
                    semaphore.withPermit {
                        ensureActive()
                        recognizeBox(rec, dict, bitmap, box)
                    }
                }
            }.awaitAll()
        }

        OnnxOcrPostProcessor.filterAndCapBoxes(recognized.filterNotNull())
    }

    private fun runDetection(session: OrtSession, source: Bitmap): List<OcrDetectedBox> {
        val origW = source.width
        val origH = source.height
        val maxEdge = max(origW, origH)
        val scale = if (maxEdge > DET_MAX_EDGE_PX) DET_MAX_EDGE_PX.toFloat() / maxEdge.toFloat() else 1f
        val targetW = (((origW * scale) / 32f).roundToInt().coerceAtLeast(1) * 32)
        val targetH = (((origH * scale) / 32f).roundToInt().coerceAtLeast(1) * 32)

        var resized: Bitmap? = null
        var inputTensor: OnnxTensor? = null
        var result: OrtSession.Result? = null
        return try {
            val detBitmap = if (targetW == origW && targetH == origH) {
                source
            } else {
                Bitmap.createScaledBitmap(source, targetW, targetH, true).also { resized = it }
            }

            val pixels = IntArray(targetW * targetH)
            detBitmap.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)

            val planeSize = targetW * targetH
            val floatData = FloatArray(3 * planeSize)
            for (i in 0 until planeSize) {
                val p = pixels[i]
                val r = ((p ushr 16) and 0xFF) / 255f
                val g = ((p ushr 8) and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                // PaddleOCR / RapidOCR PP-OCRv5 expects OpenCV BGR channel order
                floatData[i] = (b - 0.485f) / 0.229f
                floatData[planeSize + i] = (g - 0.456f) / 0.224f
                floatData[2 * planeSize + i] = (r - 0.406f) / 0.225f
            }

            val shape = longArrayOf(1L, 3L, targetH.toLong(), targetW.toLong())
            inputTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatData), shape)
            val inputName = session.inputNames.first()
            result = session.run(mapOf(inputName to inputTensor))

            val outputTensor = result[0] as OnnxTensor
            val outShape = outputTensor.info.shape
            val mapH = outShape.getOrElse(outShape.size - 2) { targetH.toLong() }.toInt()
            val mapW = outShape.getOrElse(outShape.size - 1) { targetW.toLong() }.toInt()
            val probMap = FloatArray(mapW * mapH)
            outputTensor.floatBuffer.get(probMap)

            OnnxOcrPostProcessor.extractBoxesFromProbMap(
                probMap = probMap,
                mapW = mapW,
                mapH = mapH,
                origW = origW,
                origH = origH,
                unclipScale = OnnxOcrPostProcessor.DEFAULT_UNCLIP_SCALE,
            )
        } catch (e: Exception) {
            Log.w(TAG, "ONNX det failed: ${e.message}")
            emptyList()
        } finally {
            runCatching { result?.close() }
            runCatching { inputTensor?.close() }
            resized?.recycle()
        }
    }

    private fun recognizeBox(
        session: OrtSession,
        dictionary: List<String>,
        source: Bitmap,
        box: OcrDetectedBox,
    ): OcrDetectedBox? {
        // Crop strictly from full-resolution source bitmap (never from the downscaled detector image)
        val padX = max(8, (box.height * 0.18f).roundToInt())
        val padY = max(4, (box.height * 0.12f).roundToInt())
        val left = (box.left - padX).coerceIn(0, source.width - 1)
        val top = (box.top - padY).coerceIn(0, source.height - 1)
        val right = (box.right + padX).coerceIn(left + 1, source.width)
        val bottom = (box.bottom + padY).coerceIn(top + 1, source.height)
        val cropW = (right - left).coerceAtLeast(1)
        val cropH = (bottom - top).coerceAtLeast(1)

        var cropped: Bitmap? = null
        var scaled: Bitmap? = null
        var inputTensor: OnnxTensor? = null
        var result: OrtSession.Result? = null
        return try {
            val crop = Bitmap.createBitmap(source, left, top, cropW, cropH)
            cropped = crop

            val aspect = cropW.toFloat() / cropH.toFloat()
            val targetH = REC_INPUT_HEIGHT
            val scaledW = (targetH * aspect).roundToInt().coerceIn(16, REC_MAX_WIDTH)
            val sidePad = REC_SIDE_PAD_PX
            val tensorW = max(scaledW + sidePad * 2, targetH)
            val recBitmap = Bitmap.createScaledBitmap(crop, scaledW, targetH, true).also { scaled = it }

            val pixels = IntArray(scaledW * targetH)
            recBitmap.getPixels(pixels, 0, scaledW, 0, 0, scaledW, targetH)

            val planeSize = tensorW * targetH
            // Fill with +1.0f (white in [-1, 1]) so thin edge Hangul strokes have clean white side margins
            val floatData = FloatArray(3 * planeSize) { 1.0f }
            for (y in 0 until targetH) {
                val srcRow = y * scaledW
                val dstRow = y * tensorW + sidePad
                for (x in 0 until scaledW) {
                    val p = pixels[srcRow + x]
                    val r = ((p ushr 16) and 0xFF) / 255f
                    val g = ((p ushr 8) and 0xFF) / 255f
                    val b = (p and 0xFF) / 255f
                    val dstIdx = dstRow + x
                    // PaddleOCR / RapidOCR PP-OCRv5 recognizer expects BGR in [-1, 1]
                    floatData[dstIdx] = (b - 0.5f) / 0.5f
                    floatData[planeSize + dstIdx] = (g - 0.5f) / 0.5f
                    floatData[2 * planeSize + dstIdx] = (r - 0.5f) / 0.5f
                }
            }

            val shape = longArrayOf(1L, 3L, targetH.toLong(), tensorW.toLong())
            inputTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatData), shape)
            val inputName = session.inputNames.first()
            result = session.run(mapOf(inputName to inputTensor))

            val outputTensor = result[0] as OnnxTensor
            val outShape = outputTensor.info.shape
            val timeSteps = outShape.getOrElse(1) { 0L }.toInt()
            val vocabSize = outShape.getOrElse(2) { 0L }.toInt()
            if (timeSteps <= 0 || vocabSize <= 1) return null

            val logits = FloatArray(timeSteps * vocabSize)
            outputTensor.floatBuffer.get(logits)

            val (text, confidence) = OnnxOcrPostProcessor.decodeCtc(
                logits = logits,
                timeSteps = timeSteps,
                vocabSize = vocabSize,
                dictionary = dictionary,
            )
            if (text.isBlank()) null else box.copy(text = text, confidence = confidence)
        } catch (e: Exception) {
            Log.w(TAG, "ONNX rec failed: ${e.message}")
            null
        } finally {
            runCatching { result?.close() }
            runCatching { inputTensor?.close() }
            scaled?.recycle()
            cropped?.recycle()
        }
    }

    private fun createTunedSessionOptions(): OrtSession.SessionOptions {
        val cores = Runtime.getRuntime().availableProcessors()
        val intraThreads = min(4, max(2, cores / 2))
        return OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(intraThreads)
            setInterOpNumThreads(1)
            runCatching { addXnnpack(emptyMap()) }
        }
    }

    private fun getOrCreateDetSession(): OrtSession? = synchronized(sessionLock) {
        detSession?.let { return it }
        val file = modelManager.detModelFile()
        if (!file.exists()) return null
        val options = createTunedSessionOptions()
        return try {
            env.createSession(file.absolutePath, options).also { detSession = it }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to open ONNX det session: ${e.message}")
            null
        } finally {
            runCatching { options.close() }
        }
    }

    private fun getOrCreateRecSession(script: OcrScript): OrtSession? {
        recSessions[script]?.let { return it }
        val file = modelManager.recModelFile(script)
        if (!file.exists()) return null
        val options = createTunedSessionOptions()
        return try {
            val session = env.createSession(file.absolutePath, options)
            recSessions[script] = session
            session
        } catch (e: Exception) {
            Log.w(TAG, "Failed to open ONNX rec session ($script): ${e.message}")
            null
        } finally {
            runCatching { options.close() }
        }
    }

    private fun getOrLoadDictionary(script: OcrScript): List<String> {
        return dictionaries.getOrPut(script) {
            val file = modelManager.dictFile(script)
            if (!file.exists()) return@getOrPut emptyList()
            runCatching {
                val lines = file.readLines(Charsets.UTF_8)
                    .map { it.trimEnd('\r', '\n') }
                    .dropLastWhile { it.isEmpty() }
                // Index 0 in CTC is blank; 1..N are dict lines; N+1 is trailing space token
                lines + " "
            }.getOrDefault(emptyList())
        }
    }

    override fun evictScript(script: OcrScript) {
        recSessions.remove(script)?.let { runCatching { it.close() } }
        dictionaries.remove(script)
        if (recSessions.isEmpty()) {
            synchronized(sessionLock) {
                detSession?.let { runCatching { it.close() } }
                detSession = null
            }
        }
    }

    override fun close() {
        recSessions.values.forEach { runCatching { it.close() } }
        recSessions.clear()
        dictionaries.clear()
        synchronized(sessionLock) {
            detSession?.let { runCatching { it.close() } }
            detSession = null
        }
    }

    companion object {
        private const val TAG = "ComicLiveTranslate"
        private const val DET_MAX_EDGE_PX = 1024
        private const val REC_INPUT_HEIGHT = 48
        private const val REC_SIDE_PAD_PX = 5
        private const val REC_MAX_WIDTH = 1600
        private const val RECOGNITION_PARALLELISM = 3
    }
}
