package com.melopair.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdateManagerTest {

    @Test
    fun `isNewerVersion handles multi-digit SemVer properly`() {
        assertTrue(GitHubUpdateManager.isNewerVersion("v1.10.0", "1.2.0"))
        assertTrue(GitHubUpdateManager.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(GitHubUpdateManager.isNewerVersion("2.0.0", "1.9.9"))
        assertFalse(GitHubUpdateManager.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(GitHubUpdateManager.isNewerVersion("1.1.9", "1.2.0"))
    }

    @Test
    fun `parseReleaseJson extracts tag_name, body, and apk asset url`() {
        val json = """
            {
              "tag_name": "v1.1.0",
              "name": "MeloPair v1.1.0",
              "body": "[FORCE]\n- Faster Search\n- Smooth Crossfade",
              "html_url": "https://github.com/mohit4236b-svg/melopair-android/releases/tag/v1.1.0",
              "assets": [
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://example.com/checksums.txt",
                  "content_type": "text/plain",
                  "size": 128
                },
                {
                  "name": "MeloPair-v1.1.0-release.apk",
                  "browser_download_url": "https://github.com/mohit4236b-svg/melopair-android/releases/download/v1.1.0/MeloPair-v1.1.0-release.apk",
                  "content_type": "application/vnd.android.package-archive",
                  "size": 42000000
                }
              ]
            }
        """.trimIndent()

        val release = GitHubUpdateManager.parseReleaseJson(json)
        assertNotNull(release)
        assertEquals("v1.1.0", release!!.tagName)
        assertTrue(release.body!!.contains("[FORCE]"))
        val apkAsset = release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
        assertNotNull(apkAsset)
        assertEquals(
            "https://github.com/mohit4236b-svg/melopair-android/releases/download/v1.1.0/MeloPair-v1.1.0-release.apk",
            apkAsset!!.downloadUrl
        )
    }
}
