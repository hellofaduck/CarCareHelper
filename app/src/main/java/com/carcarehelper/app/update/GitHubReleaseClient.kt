package com.carcarehelper.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Outcome of one `releases/latest` fetch; [NotConfigured] covers an unconfigured client. */
sealed interface ReleaseFetchResult {
    /** A parsed, installable release (an APK asset followed the naming convention). */
    data class Found(
        val release: ReleaseInfo,
    ) : ReleaseFetchResult

    /** HTTP 404: the repository (or its latest release) does not exist. */
    data object NotFound : ReleaseFetchResult

    /** No endpoint configured — nothing was contacted. */
    data object NotConfigured : ReleaseFetchResult

    /** HTTP 200 but the payload had no installable release (bad JSON / no APK asset). */
    data object InvalidResponse : ReleaseFetchResult

    /** Any other HTTP status or a transport failure. */
    data class NetworkError(
        val message: String,
    ) : ReleaseFetchResult
}

/**
 * The check half of the self-updater. The app wires [GitHubReleaseClient];
 * tests inject fakes.
 */
interface ReleaseClient {
    /** False when no endpoint was provided (inert client): all methods stay no-ops. */
    val configured: Boolean

    /** Fetches and parses `releases/latest`; never throws. */
    suspend fun fetchLatestRelease(): ReleaseFetchResult
}

/**
 * The network half of the self-updater: one GET against the configured
 * `releases/latest` endpoint (from [UpdateConfig]), parsed by the pure
 * [ReleaseInfoParser]. All IO runs on Dispatchers.IO.
 *
 * Inert when constructed with a null endpoint (tests, or a future seam):
 * [configured] is false and [fetchLatestRelease] returns
 * [ReleaseFetchResult.NotConfigured] without touching the network.
 */
class GitHubReleaseClient(
    private val endpoint: String?,
) : ReleaseClient {
    override val configured: Boolean
        get() = endpoint != null

    override suspend fun fetchLatestRelease(): ReleaseFetchResult =
        withContext(Dispatchers.IO) {
            val url = endpoint ?: return@withContext ReleaseFetchResult.NotConfigured
            var connection: HttpURLConnection? = null
            try {
                connection =
                    (URL(url).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        // GitHub's API versioning header; without it the payload
                        // shape is not guaranteed stable.
                        setRequestProperty("Accept", "application/vnd.github+json")
                        connectTimeout = TIMEOUT_MILLIS
                        readTimeout = TIMEOUT_MILLIS
                        instanceFollowRedirects = true
                    }
                when (val code = connection.responseCode) {
                    HTTP_NOT_FOUND -> ReleaseFetchResult.NotFound
                    in HTTP_SUCCESS_MIN..HTTP_SUCCESS_MAX -> parse(connection)
                    else -> ReleaseFetchResult.NetworkError(message = "HTTP $code")
                }
            } catch (e: IOException) {
                ReleaseFetchResult.NetworkError(e.message ?: e.javaClass.simpleName)
            } finally {
                connection?.disconnect()
            }
        }

    /** Reads the 2xx body and parses it; a useless payload is [ReleaseFetchResult.InvalidResponse]. */
    private fun parse(connection: HttpURLConnection): ReleaseFetchResult {
        val body = connection.inputStream.use { it.readBytes().decodeToString() }
        val release = ReleaseInfoParser.parseLatestRelease(body)
        return if (release == null) {
            ReleaseFetchResult.InvalidResponse
        } else {
            ReleaseFetchResult.Found(release)
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 15_000
        const val HTTP_NOT_FOUND = 404
        const val HTTP_SUCCESS_MIN = 200
        const val HTTP_SUCCESS_MAX = 299
    }
}
