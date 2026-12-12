package com.carcarehelper.app.update

import kotlinx.coroutines.CompletableDeferred
import java.io.File

/** Release client double: returns the configured result, records fetch calls. */
class FakeReleaseClient(
    private var result: ReleaseFetchResult,
    private val gate: CompletableDeferred<Unit>? = null,
) : ReleaseClient {
    override val configured: Boolean = true

    var fetchCount: Int = 0
        private set

    override suspend fun fetchLatestRelease(): ReleaseFetchResult {
        fetchCount++
        gate?.await()
        return result
    }

    fun setResult(newResult: ReleaseFetchResult) {
        result = newResult
    }
}

/** ApkDownloader double: records the requested URLs, reports one progress tick. */
class FakeApkDownloader(
    private val result: ApkDownloadResult = ApkDownloadResult.Success(File("downloaded.apk")),
) : ApkDownloader {
    val downloadCalls = mutableListOf<String>()

    override suspend fun download(
        url: String,
        expectedSha256: String?,
        onProgress: (Int) -> Unit,
    ): ApkDownloadResult {
        downloadCalls += url
        onProgress(PROGRESS_TICK)
        return result
    }

    private companion object {
        const val PROGRESS_TICK = 50
    }
}

/** In-memory [UpdateSettingsStore] for controller tests. */
class FakeUpdateSettingsStore : UpdateSettingsStore {
    private var lastCheck: Long? = null
    private var pending: PendingRelease? = null
    private var autoUpdate: Boolean = false
    private var changelog: CachedChangelog? = null
    private var lastShownChangelogVersion: String? = null

    override fun lastCheckEpochMillis(): Long? = lastCheck

    override fun setLastCheckEpochMillis(epochMillis: Long) {
        lastCheck = epochMillis
    }

    override fun pendingRelease(): PendingRelease? = pending

    override fun setPendingRelease(release: PendingRelease?) {
        pending = release
    }

    override fun cachedChangelog(): CachedChangelog? = changelog

    override fun setCachedChangelog(changelog: CachedChangelog?) {
        this.changelog = changelog
    }

    override fun lastShownChangelogVersion(): String? = lastShownChangelogVersion

    override fun setLastShownChangelogVersion(versionName: String) {
        lastShownChangelogVersion = versionName
    }

    override fun autoUpdateEnabled(): Boolean = autoUpdate

    override fun setAutoUpdateEnabled(enabled: Boolean) {
        autoUpdate = enabled
    }
}
