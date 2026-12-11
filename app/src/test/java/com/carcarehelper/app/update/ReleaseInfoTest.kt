package com.carcarehelper.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure tests of the GitHub `releases/latest` parser. The embedded fixture
 * mirrors the shape of a real api.github.com response (repo pattern: fixtures
 * embedded as constants); edge cases use minimal inline JSON.
 */
class ReleaseInfoTest {
    private val sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    private val latestReleaseJson =
        """
        {
          "url": "https://api.github.com/repos/hellofaduck/CarCareHelper/releases/17490231",
          "html_url": "https://github.com/hellofaduck/CarCareHelper/releases/tag/v0.2.0",
          "tag_name": "v0.2.0",
          "name": "CarCareHelper 0.2.0",
          "body": "What's new:\n- tire set history\n- faster CSV import\n\nsha256: $sha256\n\nInstall: download the APK below and open it.",
          "draft": false,
          "prerelease": false,
          "created_at": "2026-12-01T18:00:00Z",
          "assets": [
            {
              "name": "Source code (zip)",
              "content_type": "application/zip",
              "browser_download_url": "https://github.com/hellofaduck/CarCareHelper/archive/refs/tags/v0.2.0.zip"
            },
            {
              "name": "CarCareHelper-0.2.0-2.apk",
              "content_type": "application/vnd.android.package-archive",
              "browser_download_url": "https://github.com/hellofaduck/CarCareHelper/releases/download/v0.2.0/CarCareHelper-0.2.0-2.apk"
            },
            {
              "name": "checksums.txt",
              "content_type": "text/plain",
              "browser_download_url": "https://github.com/hellofaduck/CarCareHelper/releases/download/v0.2.0/checksums.txt"
            }
          ]
        }
        """.trimIndent()

    @Test
    fun parsesRealShapedRelease() {
        val release = ReleaseInfoParser.parseLatestRelease(latestReleaseJson)

        assertEquals("v0.2.0", release?.tag)
        assertEquals("0.2.0", release?.versionName)
        assertEquals(2L, release?.versionCode)
        assertEquals("CarCareHelper-0.2.0-2.apk", release?.apkAssetName)
        assertEquals(
            "https://github.com/hellofaduck/CarCareHelper/releases/download/v0.2.0/CarCareHelper-0.2.0-2.apk",
            release?.apkAssetUrl,
        )
        assertEquals(sha256, release?.sha256)
        // The checksum line must not leak into the shown notes.
        assertEquals(
            "What's new:\n- tire set history\n- faster CSV import\n\nsha256: $sha256\n\nInstall: " +
                "download the APK below and open it.",
            release?.notes,
        )
    }

    @Test
    fun picksTheApkAsset_notTheSourceZipOrChecksumList() {
        val release = ReleaseInfoParser.parseLatestRelease(latestReleaseJson)

        assertEquals("CarCareHelper-0.2.0-2.apk", release?.apkAssetName)
    }

    @Test
    fun releaseWithoutMatchingApkAsset_isRejected() {
        val json =
            """
            {"tag_name":"v0.2.0","body":"x","assets":[{"name":"Other-0.2.0-2.apk",
            "browser_download_url":"https://example.com/Other-0.2.0-2.apk"}]}
            """.trimIndent()

        assertNull(ReleaseInfoParser.parseLatestRelease(json))
    }

    @Test
    fun releaseWithoutAssets_isRejected() {
        assertNull(ReleaseInfoParser.parseLatestRelease("""{"tag_name":"v0.2.0","body":"x"}"""))
    }

    @Test
    fun releaseWithoutTagName_isRejected() {
        val json =
            """
            {"body":"x","assets":[{"name":"CarCareHelper-0.2.0-2.apk",
            "browser_download_url":"https://example.com/x.apk"}]}
            """.trimIndent()

        assertNull(ReleaseInfoParser.parseLatestRelease(json))
    }

    @Test
    fun invalidJson_isRejected() {
        assertNull(ReleaseInfoParser.parseLatestRelease("not json at all"))
        assertNull(ReleaseInfoParser.parseLatestRelease("[]"))
    }

    @Test
    fun assetNames_followTheNamingConvention() {
        assertEquals(
            ReleaseAssetName(versionName = "0.2.0", versionCode = 2),
            ReleaseInfoParser.parseAssetName("CarCareHelper-0.2.0-2.apk"),
        )
        assertEquals(
            ReleaseAssetName(versionName = "1.10.3", versionCode = 42),
            ReleaseInfoParser.parseAssetName("CarCareHelper-1.10.3-42.apk"),
        )
    }

    @Test
    fun assetNameWithPreReleaseVersionName_stillParses() {
        // The versionCode is the LAST dash-number before .apk.
        assertEquals(
            ReleaseAssetName(versionName = "0.3.0-beta.1", versionCode = 3),
            ReleaseInfoParser.parseAssetName("CarCareHelper-0.3.0-beta.1-3.apk"),
        )
    }

    @Test
    fun malformedAssetNames_areRejected() {
        assertNull(ReleaseInfoParser.parseAssetName("Other-0.2.0-2.apk"))
        assertNull(ReleaseInfoParser.parseAssetName("CarCareHelper-0.2.0.apk"))
        assertNull(ReleaseInfoParser.parseAssetName("CarCareHelper-0.2.0-beta.apk"))
        assertNull(ReleaseInfoParser.parseAssetName("CarCareHelper-0.2.0-2.zip"))
        assertNull(ReleaseInfoParser.parseAssetName("CarCareHelper--2.apk"))
        assertNull(ReleaseInfoParser.parseAssetName(""))
    }

    @Test
    fun sha256Line_isExtractedFromBody() {
        val body = "Notes\n\nsha256: $sha256\n\nMore"
        assertEquals(sha256, ReleaseInfoParser.sha256FromBody(body))
    }

    @Test
    fun sha256Line_isCaseInsensitive_andTrimsWhitespace() {
        val body = "SHA256:   $sha256   \nend"
        assertEquals(sha256, ReleaseInfoParser.sha256FromBody(body))
    }

    @Test
    fun sha256Absent_returnsNull() {
        assertNull(ReleaseInfoParser.sha256FromBody("no checksum here"))
        assertNull(ReleaseInfoParser.sha256FromBody(null))
    }

    @Test
    fun sha256WithWrongLength_isRejected() {
        val short = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abc"
        assertNull(ReleaseInfoParser.sha256FromBody("sha256: $short"))
    }

    @Test
    fun sha256WithNonHexCharacters_isRejected() {
        val notHex = sha256.replaceRange(0, 2, "zz")
        assertNull(ReleaseInfoParser.sha256FromBody("sha256: $notHex"))
    }

    @Test
    fun sha256Inline_notOnItsOwnLine_isRejected() {
        assertNull(ReleaseInfoParser.sha256FromBody("hash is sha256: $sha256 indeed"))
    }
}
