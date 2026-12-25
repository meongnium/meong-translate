package com.comiclivetranslate.app.data.translation

import com.comiclivetranslate.app.domain.model.ModelDownloadState
import com.comiclivetranslate.app.domain.model.SourceLanguage
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class MlKitModelManager(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val remoteModelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }

    private val _modelStates = MutableStateFlow<Map<SourceLanguage, ModelDownloadState>>(
        SourceLanguage.entries.associateWith { ModelDownloadState.Checking },
    )
    val modelStates: StateFlow<Map<SourceLanguage, ModelDownloadState>> = _modelStates.asStateFlow()

    fun isLanguageReady(language: SourceLanguage): Boolean {
        return _modelStates.value[language] == ModelDownloadState.Downloaded
    }

    fun readyLanguages(): Set<SourceLanguage> {
        return _modelStates.value
            .filterValues { it == ModelDownloadState.Downloaded }
            .keys
    }

    suspend fun refreshAllStates() = withContext(ioDispatcher) {
        val englishDownloaded = isLanguageDownloaded(TranslateLanguage.ENGLISH)
        val updated = SourceLanguage.entries.associateWith { language ->
            val current = _modelStates.value[language]
            if (current is ModelDownloadState.Downloading) {
                current
            } else {
                val sourceDownloaded = isLanguageDownloaded(language.mlKitCode)
                if (sourceDownloaded && englishDownloaded) {
                    ModelDownloadState.Downloaded
                } else {
                    ModelDownloadState.NotDownloaded
                }
            }
        }
        _modelStates.update { updated }
    }

    suspend fun downloadModel(language: SourceLanguage): Result<Unit> = withContext(ioDispatcher) {
        _modelStates.update { it + (language to ModelDownloadState.Downloading) }
        try {
            val conditions = DownloadConditions.Builder().build()
            val sourceModel = TranslateRemoteModel.Builder(language.mlKitCode).build()
            val englishModel = TranslateRemoteModel.Builder(TranslateLanguage.ENGLISH).build()

            if (!isLanguageDownloaded(TranslateLanguage.ENGLISH)) {
                remoteModelManager.download(englishModel, conditions).await()
            }
            if (!isLanguageDownloaded(language.mlKitCode)) {
                remoteModelManager.download(sourceModel, conditions).await()
            }

            _modelStates.update { it + (language to ModelDownloadState.Downloaded) }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: "Network or storage error"
            _modelStates.update { it + (language to ModelDownloadState.Error(msg)) }
            Result.failure(e)
        }
    }

    suspend fun deleteModel(language: SourceLanguage): Result<Unit> = withContext(ioDispatcher) {
        try {
            val sourceModel = TranslateRemoteModel.Builder(language.mlKitCode).build()
            remoteModelManager.deleteDownloadedModel(sourceModel).await()
            _modelStates.update { it + (language to ModelDownloadState.NotDownloaded) }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: "Delete failed"
            _modelStates.update { it + (language to ModelDownloadState.Error(msg)) }
            Result.failure(e)
        }
    }

    private suspend fun isLanguageDownloaded(langCode: String): Boolean {
        return try {
            val model = TranslateRemoteModel.Builder(langCode).build()
            remoteModelManager.isModelDownloaded(model).await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        const val ESTIMATED_PACK_SIZE_MB = 30
    }
}
