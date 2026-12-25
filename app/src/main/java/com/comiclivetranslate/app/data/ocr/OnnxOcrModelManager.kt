package com.comiclivetranslate.app.data.ocr

import android.content.Context
import com.comiclivetranslate.app.domain.model.ModelDownloadState
import com.comiclivetranslate.app.domain.model.OcrScript
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class OnnxScriptPackSpec(
    val script: OcrScript,
    val displayName: String,
    val recFileName: String,
    val recUrl: String,
    val recMinBytes: Long,
    val dictFileName: String,
    val dictUrl: String,
    val dictMinBytes: Long,
    val estimatedTotalMb: Int,
)

/**
 * On-demand per-script PP-OCRv5 Mobile ONNX model manager stored in filesDir/onnx_ocr/.
 * - Uses atomic .tmp download + minimum byte-size verification + atomic rename.
 * - Shares one 4.6 MB detector across all scripts; deletes detector automatically when 0 scripts remain.
 * - All URLs verified HTTP 200 OK from official RapidAI/RapidOCR v3.10.0 release.
 */
class OnnxOcrModelManager(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val modelsDir = File(context.filesDir, "onnx_ocr")

    private val _scriptStates = MutableStateFlow<Map<OcrScript, ModelDownloadState>>(
        OcrScript.entries.associateWith { ModelDownloadState.Checking },
    )
    val scriptStates: StateFlow<Map<OcrScript, ModelDownloadState>> = _scriptStates.asStateFlow()

    fun isScriptReady(script: OcrScript): Boolean {
        val spec = specFor(script)
        return isValidFile(detModelFile(), DET_MIN_BYTES) &&
            isValidFile(File(modelsDir, spec.recFileName), spec.recMinBytes) &&
            isValidFile(File(modelsDir, spec.dictFileName), spec.dictMinBytes)
    }

    fun detModelFile(): File = File(modelsDir, DET_FILE_NAME)
    fun recModelFile(script: OcrScript): File = File(modelsDir, specFor(script).recFileName)
    fun dictFile(script: OcrScript): File = File(modelsDir, specFor(script).dictFileName)

    suspend fun refreshAllStates() = withContext(ioDispatcher) {
        val updated = OcrScript.entries.associateWith { script ->
            val current = _scriptStates.value[script]
            if (current is ModelDownloadState.Downloading) {
                current
            } else if (isScriptReady(script)) {
                ModelDownloadState.Downloaded
            } else {
                ModelDownloadState.NotDownloaded
            }
        }
        _scriptStates.update { updated }
    }

    suspend fun downloadScriptPack(script: OcrScript): Result<Unit> = withContext(ioDispatcher) {
        _scriptStates.update { it + (script to ModelDownloadState.Downloading) }
        try {
            if (!modelsDir.exists()) modelsDir.mkdirs()

            val detTarget = detModelFile()
            if (!isValidFile(detTarget, DET_MIN_BYTES)) {
                downloadAtomic(DET_URL, detTarget, DET_MIN_BYTES)
            }

            val spec = specFor(script)
            val recTarget = File(modelsDir, spec.recFileName)
            if (!isValidFile(recTarget, spec.recMinBytes)) {
                downloadAtomic(spec.recUrl, recTarget, spec.recMinBytes)
            }

            val dictTarget = File(modelsDir, spec.dictFileName)
            if (!isValidFile(dictTarget, spec.dictMinBytes)) {
                downloadAtomic(spec.dictUrl, dictTarget, spec.dictMinBytes)
            }

            _scriptStates.update { it + (script to ModelDownloadState.Downloaded) }
            Result.success(Unit)
        } catch (e: CancellationException) {
            _scriptStates.update {
                it + (script to if (isScriptReady(script)) ModelDownloadState.Downloaded else ModelDownloadState.NotDownloaded)
            }
            throw e
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: "Download failed"
            _scriptStates.update { it + (script to ModelDownloadState.Error(msg)) }
            Result.failure(e)
        }
    }

    suspend fun deleteScriptPack(script: OcrScript): Result<Unit> = withContext(ioDispatcher) {
        try {
            val spec = specFor(script)
            File(modelsDir, spec.recFileName).delete()
            File(modelsDir, spec.dictFileName).delete()
            _scriptStates.update { it + (script to ModelDownloadState.NotDownloaded) }

            val anyRemaining = OcrScript.entries.any { other ->
                other != script && isScriptReady(other)
            }
            if (!anyRemaining) {
                detModelFile().delete()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: "Delete failed"
            _scriptStates.update { it + (script to ModelDownloadState.Error(msg)) }
            Result.failure(e)
        }
    }

    private fun downloadAtomic(urlStr: String, target: File, minBytes: Long) {
        val tmpFile = File(target.parentFile, "${target.name}.tmp")
        if (tmpFile.exists()) tmpFile.delete()

        var conn: HttpURLConnection? = null
        try {
            var currentUrl = urlStr
            var redirects = 0
            while (redirects < 5) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 10_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "MeongTranslate-Android")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: break
                    conn.disconnect()
                    currentUrl = loc
                    redirects++
                } else {
                    if (code != HttpURLConnection.HTTP_OK) {
                        throw IllegalStateException("HTTP $code")
                    }
                    break
                }
            }

            val connection = conn ?: throw IllegalStateException("No connection")
            var total = 0L
            connection.inputStream.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        total += read
                    }
                    output.fd.sync()
                }
            }

            if (total < minBytes) {
                tmpFile.delete()
                throw IllegalStateException("Corrupt or truncated file ($total bytes)")
            }
            if (target.exists()) target.delete()
            if (!tmpFile.renameTo(target)) {
                tmpFile.delete()
                throw IllegalStateException("Atomic rename failed")
            }
        } catch (e: Exception) {
            tmpFile.delete()
            throw e
        } finally {
            conn?.disconnect()
        }
    }

    private fun isValidFile(file: File, minBytes: Long): Boolean {
        return file.exists() && file.isFile && file.length() >= minBytes
    }

    companion object {
        private const val BASE_URL = "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0"

        const val DET_FILE_NAME = "ch_PP-OCRv5_det_mobile.onnx"
        const val DET_URL = "$BASE_URL/onnx/PP-OCRv5/det/$DET_FILE_NAME"
        private const val DET_MIN_BYTES = 4_000_000L

        val SPECS: Map<OcrScript, OnnxScriptPackSpec> = mapOf(
            OcrScript.LATIN to OnnxScriptPackSpec(
                script = OcrScript.LATIN,
                displayName = "Latin (ES/PT/FR/IT)",
                recFileName = "latin_PP-OCRv5_rec_mobile.onnx",
                recUrl = "$BASE_URL/onnx/PP-OCRv5/rec/latin_PP-OCRv5_rec_mobile.onnx",
                recMinBytes = 6_000_000L,
                dictFileName = "ppocrv5_latin_dict.txt",
                dictUrl = "$BASE_URL/paddle/PP-OCRv5/rec/latin_PP-OCRv5_rec_mobile/ppocrv5_latin_dict.txt",
                dictMinBytes = 500L,
                estimatedTotalMb = 12,
            ),
            OcrScript.KOREAN to OnnxScriptPackSpec(
                script = OcrScript.KOREAN,
                displayName = "Korean (KR)",
                recFileName = "korean_PP-OCRv5_rec_mobile.onnx",
                recUrl = "$BASE_URL/onnx/PP-OCRv5/rec/korean_PP-OCRv5_rec_mobile.onnx",
                recMinBytes = 10_000_000L,
                dictFileName = "ppocrv5_korean_dict.txt",
                dictUrl = "$BASE_URL/paddle/PP-OCRv5/rec/korean_PP-OCRv5_rec_mobile/ppocrv5_korean_dict.txt",
                dictMinBytes = 10_000L,
                estimatedTotalMb = 17,
            ),
            OcrScript.JAPANESE to OnnxScriptPackSpec(
                script = OcrScript.JAPANESE,
                displayName = "Japanese (JP)",
                recFileName = "ch_PP-OCRv5_rec_mobile.onnx",
                recUrl = "$BASE_URL/onnx/PP-OCRv5/rec/ch_PP-OCRv5_rec_mobile.onnx",
                recMinBytes = 13_000_000L,
                dictFileName = "ppocrv5_dict.txt",
                dictUrl = "$BASE_URL/paddle/PP-OCRv5/rec/ch_PP-OCRv5_rec_mobile/ppocrv5_dict.txt",
                dictMinBytes = 20_000L,
                estimatedTotalMb = 20,
            ),
        )

        fun specFor(script: OcrScript): OnnxScriptPackSpec = SPECS.getValue(script)
    }
}
