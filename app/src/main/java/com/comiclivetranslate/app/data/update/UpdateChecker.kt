package com.comiclivetranslate.app.data.update

import com.comiclivetranslate.app.BuildConfig
import com.comiclivetranslate.app.domain.update.UpdateCheckResult
import com.comiclivetranslate.app.domain.update.UpdateReleaseParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 100% Manual GitHub Releases update checker using standard HttpURLConnection.
 * Never runs automatically in the background; only invoked when the user taps "Check for Updates".
 */
class UpdateChecker(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun checkForUpdate(
        currentVersion: String = BuildConfig.VERSION_NAME,
        repo: String = BuildConfig.GITHUB_REPO,
    ): UpdateCheckResult = withContext(ioDispatcher) {
        val trimmedRepo = repo.trim()
        if (trimmedRepo.isEmpty() || trimmedRepo.contains("<USERNAME>") || trimmedRepo.contains("<REPO>")) {
            return@withContext UpdateCheckResult.NoReleases
        }

        var conn: HttpURLConnection? = null
        try {
            val url = URL("https://api.github.com/repos/$trimmedRepo/releases/latest")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "MeongTranslate-Android/$currentVersion")
            }

            val code = conn.responseCode
            when (code) {
                HttpURLConnection.HTTP_OK -> {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    UpdateReleaseParser.parseLatestRelease(body, currentVersion)
                }
                HttpURLConnection.HTTP_NOT_FOUND -> UpdateCheckResult.NoReleases
                else -> UpdateCheckResult.Error("HTTP $code")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            UpdateCheckResult.Offline
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.localizedMessage ?: "Unknown error")
        } finally {
            conn?.disconnect()
        }
    }
}
