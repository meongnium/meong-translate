package com.comiclivetranslate.app.domain.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateReleaseParserTest {

    @Test
    fun `compares semantic versions accurately across v-prefix and multi-digit segments`() {
        assertTrue(UpdateReleaseParser.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(UpdateReleaseParser.isNewerVersion("v1.10.0", "1.2.0"))
        assertTrue(UpdateReleaseParser.isNewerVersion("2.0.0", "1.9.9"))
        assertFalse(UpdateReleaseParser.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(UpdateReleaseParser.isNewerVersion("v0.9.9", "1.0.0"))
    }

    @Test
    fun `extracts arm64 apk asset from GitHub Releases JSON when newer version exists`() {
        val json = """
            {
              "tag_name": "v1.0.1",
              "html_url": "https://github.com/example/meong/releases/tag/v1.0.1",
              "assets": [
                {
                  "name": "MeongTranslate-v1.0.1-universal.apk",
                  "browser_download_url": "https://github.com/example/meong/releases/download/v1.0.1/MeongTranslate-v1.0.1-universal.apk"
                },
                {
                  "name": "MeongTranslate-v1.0.1-arm64.apk",
                  "browser_download_url": "https://github.com/example/meong/releases/download/v1.0.1/MeongTranslate-v1.0.1-arm64.apk"
                }
              ]
            }
        """.trimIndent()

        val result = UpdateReleaseParser.parseLatestRelease(json, currentVersion = "1.0.0")
        assertEquals(
            UpdateCheckResult.UpdateAvailable(
                latestVersion = "v1.0.1",
                downloadUrl = "https://github.com/example/meong/releases/download/v1.0.1/MeongTranslate-v1.0.1-arm64.apk",
            ),
            result,
        )
    }

    @Test
    fun `falls back to release html_url when no apk asset is attached and returns UpToDate on same version`() {
        val noAssetJson = """
            {
              "tag_name": "v1.1.0",
              "html_url": "https://github.com/example/meong/releases/tag/v1.1.0",
              "assets": []
            }
        """.trimIndent()
        assertEquals(
            UpdateCheckResult.UpdateAvailable(
                latestVersion = "v1.1.0",
                downloadUrl = "https://github.com/example/meong/releases/tag/v1.1.0",
            ),
            UpdateReleaseParser.parseLatestRelease(noAssetJson, currentVersion = "1.0.0"),
        )

        val sameVersionJson = """
            {
              "tag_name": "v1.0.0",
              "html_url": "https://github.com/example/meong/releases/tag/v1.0.0",
              "assets": []
            }
        """.trimIndent()
        assertEquals(
            UpdateCheckResult.UpToDate,
            UpdateReleaseParser.parseLatestRelease(sameVersionJson, currentVersion = "1.0.0"),
        )
    }
}
