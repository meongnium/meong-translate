package com.comiclivetranslate.app.domain.update

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val latestVersion: String, val downloadUrl: String) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data object NoReleases : UpdateCheckResult
    data object Offline : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

/**
 * Pure-Kotlin GitHub Releases JSON parser & SemVer comparator (zero Android framework stubs,
 * 100% deterministic in JVM unit tests).
 */
object UpdateReleaseParser {

    private val TAG_NAME_REGEX = Regex(""""tag_name"\s*:\s*"([^"]+)"""")
    private val HTML_URL_REGEX = Regex(""""html_url"\s*:\s*"([^"]+)"""")
    private val BROWSER_DOWNLOAD_URL_REGEX = Regex(""""browser_download_url"\s*:\s*"([^"]+)"""")

    fun parseLatestRelease(json: String, currentVersion: String): UpdateCheckResult {
        val rawTag = TAG_NAME_REGEX.find(json)?.groupValues?.getOrNull(1)?.trim()
            ?: return UpdateCheckResult.Error("Invalid release response")

        if (!isNewerVersion(latestTag = rawTag, currentVersion = currentVersion)) {
            return UpdateCheckResult.UpToDate
        }

        val apkUrls = BROWSER_DOWNLOAD_URL_REGEX.findAll(json)
            .map { unescapeJsonUrl(it.groupValues[1]) }
            .filter { it.endsWith(".apk", ignoreCase = true) }
            .toList()

        val htmlUrl = HTML_URL_REGEX.find(json)?.groupValues?.getOrNull(1)?.let(::unescapeJsonUrl)

        val preferredDownloadUrl = apkUrls.firstOrNull { it.contains("arm64", ignoreCase = true) }
            ?: apkUrls.firstOrNull()
            ?: htmlUrl
            ?: return UpdateCheckResult.Error("Missing download URL")

        val normalizedDisplayTag = if (rawTag.startsWith("v", ignoreCase = true)) rawTag else "v$rawTag"
        return UpdateCheckResult.UpdateAvailable(
            latestVersion = normalizedDisplayTag,
            downloadUrl = preferredDownloadUrl,
        )
    }

    fun isNewerVersion(latestTag: String, currentVersion: String): Boolean {
        val latest = parseSemVer(latestTag)
        val current = parseSemVer(currentVersion)
        if (latest.isEmpty() || current.isEmpty()) return false

        val maxLen = maxOf(latest.size, current.size)
        for (i in 0 until maxLen) {
            val l = latest.getOrElse(i) { 0 }
            val c = current.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }

    private fun parseSemVer(raw: String): List<Int> {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        return cleaned.split('.').mapNotNull { it.toIntOrNull() }
    }

    private fun unescapeJsonUrl(url: String): String = url.replace("\\/", "/")
}
