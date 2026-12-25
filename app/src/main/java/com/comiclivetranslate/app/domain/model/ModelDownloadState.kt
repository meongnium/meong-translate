package com.comiclivetranslate.app.domain.model

import androidx.compose.runtime.Immutable

@Immutable
sealed interface ModelDownloadState {
    data object Checking : ModelDownloadState
    data object NotDownloaded : ModelDownloadState
    data object Downloading : ModelDownloadState
    data object Downloaded : ModelDownloadState
    data class Error(val message: String) : ModelDownloadState
}
