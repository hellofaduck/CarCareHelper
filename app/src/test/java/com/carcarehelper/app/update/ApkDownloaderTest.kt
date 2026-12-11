package com.carcarehelper.app.update

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Tests of the streaming APK downloader with bytes injected through the
 * [ApkStreamOpener] seam (no network): happy path writes + digests, corrupted
 * digest deletes the partial file, transport failure becomes NetworkError.
 * The download API is suspend; tests drive it to completion via runBlocking.
 */
class ApkDownloaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val bytes = "a fake release apk payload".repeat(300).encodeToByteArray()

    private fun expectedSha256(): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    /** Rotated first byte: same length, different content → different digest. */
    private fun corruptedBytes(): ByteArray = bytes.drop(1).toByteArray() + byteArrayOf(bytes[0])

    private fun opener(
        contentLength: Long? = bytes.size.toLong(),
        payload: ByteArray = bytes,
    ): ApkStreamOpener =
        ApkStreamOpener { url ->
            if (url == BAD_URL) throw IOException("HTTP 404")
            ApkStream(contentLength, ByteArrayInputStream(payload))
        }

    private fun downloader(payload: ByteArray = bytes): HttpApkDownloader =
        HttpApkDownloader(temp.newFolder("updates"), opener(payload = payload))

    private fun runDownload(
        downloader: HttpApkDownloader,
        url: String = APK_URL,
        expectedSha256: String? = expectedSha256(),
    ): Pair<ApkDownloadResult, List<Int>> {
        val progress = mutableListOf<Int>()
        val result =
            runBlocking {
                downloader.download(url, expectedSha256) { percent -> progress += percent }
            }
        return result to progress
    }

    @Test
    fun success_reportsMonotonicProgress_andNamesTheFileAfterTheAsset() {
        val (result, progress) = runDownload(downloader())

        assertTrue(result is ApkDownloadResult.Success)
        val file = (result as ApkDownloadResult.Success).file
        assertEquals("CarCareHelper-0.2.0-2.apk", file.name)
        assertTrue(file.exists())
        assertEquals(bytes.size.toLong(), file.length())
        assertTrue(progress.isNotEmpty())
        assertTrue(progress == progress.sorted() && progress.last() == 100)
    }

    @Test
    fun corruptedDigest_deletesTheFile_andReportsChecksumMismatch() {
        val (result, _) = runDownload(downloader(payload = corruptedBytes()))

        assertEquals(ApkDownloadResult.ChecksumMismatch, result)
        assertFalse(File(temp.root, "updates/CarCareHelper-0.2.0-2.apk").exists())
    }

    @Test
    fun releaseWithoutChecksum_failsClosed() {
        val (result, _) = runDownload(downloader(), expectedSha256 = null)

        assertEquals(ApkDownloadResult.ChecksumMismatch, result)
        assertFalse(File(temp.root, "updates/CarCareHelper-0.2.0-2.apk").exists())
    }

    @Test
    fun transportFailure_mapsToNetworkError() {
        val (result, _) = runDownload(downloader(), url = BAD_URL)

        assertTrue(result is ApkDownloadResult.NetworkError)
    }

    @Test
    fun unknownContentLength_stillDownloads_withoutProgressCalls() {
        val noLengthOpener = ApkStreamOpener { ApkStream(contentLength = null, input = ByteArrayInputStream(bytes)) }
        val downloader = HttpApkDownloader(temp.newFolder("updates2"), noLengthOpener)
        val progress = mutableListOf<Int>()
        val result =
            runBlocking {
                downloader.download(APK_URL, expectedSha256()) { percent -> progress += percent }
            }

        assertTrue(result is ApkDownloadResult.Success)
        assertTrue(progress.isEmpty())
    }

    @Test
    fun fileNameFor_takesTheLastUrlSegment() {
        assertEquals(
            "CarCareHelper-0.2.0-2.apk",
            fileNameFor("https://github.com/o/r/releases/download/v1/CarCareHelper-0.2.0-2.apk"),
        )
        assertEquals("update.apk", fileNameFor("https://github.com/o/r/releases/download/v1/"))
    }

    private companion object {
        const val APK_URL =
            "https://github.com/hellofaduck/CarCareHelper/releases/download/v0.2.0/CarCareHelper-0.2.0-2.apk"
        const val BAD_URL = "https://github.com/hellofaduck/CarCareHelper/releases/download/v9/broken.apk"
    }
}
