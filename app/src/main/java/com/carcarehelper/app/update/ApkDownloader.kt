package com.carcarehelper.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale

/** Outcome of one APK download; failures always leave no partial file behind. */
sealed interface ApkDownloadResult {
    /** The complete, digest-verified APK in the update cache directory. */
    data class Success(
        val file: File,
    ) : ApkDownloadResult

    /** The digest of the received bytes did not match the release's published sha256. */
    data object ChecksumMismatch : ApkDownloadResult

    /** Transport failure (DNS, connect, HTTP error, truncated stream). */
    data class NetworkError(
        val message: String,
    ) : ApkDownloadResult
}

/** The download half of the self-updater; tests inject fakes over this seam. */
interface ApkDownloader {
    /**
     * Streams [url] into the update cache, computing the SHA-256 while
     * streaming and reporting integer percent through [onProgress] whenever
     * it changes (only when the server declares a Content-Length). Returns
     * [ApkDownloadResult.Success] only when the received bytes' digest matches
     * [expectedSha256] — a release without a published checksum fails closed.
     */
    suspend fun download(
        url: String,
        expectedSha256: String?,
        onProgress: (Int) -> Unit,
    ): ApkDownloadResult
}

/** One opened download stream plus the size the server declared, if any. */
class ApkStream(
    val contentLength: Long?,
    val input: InputStream,
)

/** Seam for opening the download stream; tests hand over byte arrays. */
fun interface ApkStreamOpener {
    /** Opens [url]; transport failures surface as IOException. */
    fun open(url: String): ApkStream
}

/**
 * Streaming APK downloader: writes `cache/updates/<assetName>`, digests the
 * bytes WHILE streaming (DigestInputStream), reports percent by the declared
 * Content-Length and deletes the partial file on any failure. Verifies against
 * the release body's `sha256:` line before claiming success — an unverified
 * APK is never handed to the installer.
 */
class HttpApkDownloader(
    private val cacheDir: File,
    private val opener: ApkStreamOpener = HttpApkStreamOpener(),
) : ApkDownloader {
    override suspend fun download(
        url: String,
        expectedSha256: String?,
        onProgress: (Int) -> Unit,
    ): ApkDownloadResult =
        withContext(Dispatchers.IO) {
            val target = File(cacheDir, fileNameFor(url))
            try {
                openAndCopy(url, expectedSha256, target, onProgress)
            } catch (e: IOException) {
                target.delete()
                ApkDownloadResult.NetworkError(e.message ?: e.javaClass.simpleName)
            }
        }

    private fun openAndCopy(
        url: String,
        expectedSha256: String?,
        target: File,
        onProgress: (Int) -> Unit,
    ): ApkDownloadResult {
        val opened =
            runCatching { opener.open(url) }.getOrNull()
                ?: return ApkDownloadResult.NetworkError(message = OPEN_FAILED)
        return opened.input.use { input ->
            copyWithDigest(input, opened.contentLength, expectedSha256, target, onProgress)
        }
    }

    private fun copyWithDigest(
        input: InputStream,
        contentLength: Long?,
        expectedSha256: String?,
        target: File,
        onProgress: (Int) -> Unit,
    ): ApkDownloadResult {
        cacheDir.mkdirs()
        val digestInput = DigestInputStream(input, MessageDigest.getInstance("SHA-256"))
        var lastReportedPercent = 0
        target.outputStream().use { output ->
            val buffer = ByteArray(BUFFER_SIZE_BYTES)
            var totalBytes = 0L
            var read = digestInput.read(buffer)
            while (read >= 0) {
                output.write(buffer, 0, read)
                totalBytes += read
                val percent = percentOf(totalBytes, contentLength)
                if (percent != lastReportedPercent) {
                    lastReportedPercent = percent
                    onProgress(percent)
                }
                read = digestInput.read(buffer)
            }
        }
        return verify(target, digestInput.messageDigest, expectedSha256)
    }

    /**
     * Fail closed: a mismatched digest AND a release body without a usable
     * checksum line both end here — the partial file is deleted and the
     * updater reports a checksum error instead of installing anything.
     */
    private fun verify(
        target: File,
        digest: MessageDigest,
        expectedSha256: String?,
    ): ApkDownloadResult =
        if (digest.hex() == expectedSha256?.lowercase(Locale.US)) {
            ApkDownloadResult.Success(target)
        } else {
            target.delete()
            ApkDownloadResult.ChecksumMismatch
        }

    private fun percentOf(
        totalBytes: Long,
        contentLength: Long?,
    ): Int =
        if (contentLength == null || contentLength <= 0) {
            0
        } else {
            ((totalBytes * 100) / contentLength).toInt().coerceIn(0, 100)
        }

    private fun MessageDigest.hex(): String = digest().joinToString("") { "%02x".format(it) }

    private companion object {
        const val BUFFER_SIZE_BYTES = 64 * 1024
        const val OPEN_FAILED = "Could not open the download stream"
    }
}

/** `<assetName>` is the URL's last segment (GitHub release asset URLs end with it). */
internal fun fileNameFor(url: String): String = url.substringAfterLast('/').ifBlank { "update.apk" }

/**
 * The production [ApkStreamOpener]: a GET over HttpURLConnection that follows
 * redirects onto objects.githubusercontent.com and reports the declared
 * Content-Length. Failures throw IOException; [HttpApkDownloader] maps them.
 */
class HttpApkStreamOpener : ApkStreamOpener {
    override fun open(url: String): ApkStream {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = TIMEOUT_MILLIS
            connection.readTimeout = TIMEOUT_MILLIS
            connection.instanceFollowRedirects = true
            val contentLength = connection.contentLengthLong
            return ApkStream(
                contentLength = if (contentLength >= 0) contentLength else null,
                input = connection.inputStream,
            )
        } catch (e: IOException) {
            connection.disconnect()
            throw e
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 15_000
    }
}
