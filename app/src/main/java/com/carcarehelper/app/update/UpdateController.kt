package com.carcarehelper.app.update

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * State machine of the update card: idle → checking → available → downloading
 * → ready, with errors reported as one-shot events (the card falls back to
 * «available» after a failed download so the user can retry).
 */
sealed interface UpdateState {
    /** Nothing pending; the card offers a manual check. */
    data object Idle : UpdateState

    /** A check (manual or silent startup check) is in flight. */
    data object Checking : UpdateState

    /** A newer release was found; offers the download. */
    data class Available(
        val release: ReleaseInfo,
    ) : UpdateState

    /** The release APK is streaming in; [percent] is 0..100. */
    data class Downloading(
        val release: ReleaseInfo,
        val percent: Int,
    ) : UpdateState

    /** The verified APK sits in the update cache; offers the system installer. */
    data class Ready(
        val release: ReleaseInfo,
        val file: File,
    ) : UpdateState
}

/** One-shot update outcomes; the Settings screen shows them as snackbars. */
sealed interface UpdateUiEvent {
    /** Checked and nothing newer than the installed build. */
    data object UpToDate : UpdateUiEvent

    data object NotFound : UpdateUiEvent

    data object NetworkError : UpdateUiEvent

    data object ChecksumError : UpdateUiEvent

    data object GenericError : UpdateUiEvent
}

/**
 * Drives the whole self-update flow: the manual card actions plus the silent
 * startup check. Re-entrancy is guarded like the backup flow (a second action
 * while checking/downloading returns immediately). All work launches on the
 * injected [scope] — the app container passes the application scope, so
 * downloads outlive navigation.
 */
class UpdateController(
    private val client: ReleaseClient,
    private val downloader: ApkDownloader,
    private val installer: UpdateInstaller,
    private val store: UpdateSettingsStore,
    private val scope: CoroutineScope,
    private val installedVersionCode: () -> Long,
) {
    private val stateFlow = MutableStateFlow<UpdateState>(initialState())

    val state: StateFlow<UpdateState> = stateFlow.asStateFlow()

    private val eventsFlow = MutableSharedFlow<UpdateUiEvent>(extraBufferCapacity = 1)

    val events: SharedFlow<UpdateUiEvent> = eventsFlow

    /** Manual check from the Settings card; outcomes surface as snackbars. */
    fun checkNow() {
        runCheck(silent = false)
    }

    /**
     * Silent on-start check (launched by [UpdateConfig] only when the user has
     * opted in and the once-a-day cadence is due): a found release moves the
     * card to «available», failures emit nothing. The manual card state still
     * shows «checking» if the user happens to be watching.
     */
    fun runStartupCheck() {
        runCheck(silent = true)
    }

    /** Downloads the offered release into the update cache; Ready state enables install(). */
    fun download() {
        if (!client.configured || isRunning()) return
        val release = (stateFlow.value as? UpdateState.Available)?.release ?: return
        stateFlow.value = UpdateState.Downloading(release, percent = 0)
        scope.launch {
            val result =
                downloader.download(release.apkAssetUrl, release.sha256) { percent ->
                    stateFlow.value = UpdateState.Downloading(release, percent)
                }
            onDownloaded(release, result)
        }
    }

    /** Hands the verified APK to the system installer; user-visible, never silent. */
    fun install() {
        val ready = stateFlow.value as? UpdateState.Ready ?: return
        installer.install(ready.file)
    }

    private fun runCheck(silent: Boolean) {
        if (!client.configured || isRunning()) return
        stateFlow.value = UpdateState.Checking
        scope.launch {
            val result = client.fetchLatestRelease()
            store.setLastCheckEpochMillis(System.currentTimeMillis())
            onFetched(result, silent)
        }
    }

    private fun onFetched(
        result: ReleaseFetchResult,
        silent: Boolean,
    ) {
        when (result) {
            is ReleaseFetchResult.Found ->
                if (UpdatePolicy.isNewer(result.release.versionCode, installedVersionCode())) {
                    store.setPendingRelease(result.release.toPendingRelease())
                    // Offline changelog cache for the post-update «What's new»
                    // dialog: written at check time (silent checks included,
                    // always overwritten), read after the APK installs.
                    store.setCachedChangelog(
                        CachedChangelog(
                            versionName = result.release.versionName,
                            notes = result.release.notes.orEmpty(),
                        ),
                    )
                    stateFlow.value = UpdateState.Available(result.release)
                } else {
                    store.setPendingRelease(null)
                    // The fetched release IS the installed build: cache its
                    // notes so the «What's new» dialog also covers updates
                    // that never ran a Found check for their own version — a
                    // sideloaded APK, or the transition into the version that
                    // introduced this cache. Zero extra network: the notes
                    // come from the very fetch that reported up-to-date.
                    // Written BEFORE the event so the manual-check host reads
                    // them at event time: a manual check opens the dialog
                    // same-launch (the Settings screen hosts it next to the
                    // «up to date» snackbar). The silent startup check has no
                    // same-launch host (the shell gate has already evaluated
                    // this launch), so its dialog appears on the NEXT launch
                    // via the gate — the accepted trade for sideloaded
                    // updates. Regular updater transitions don't wait either:
                    // their notes were cached at Found-time above, so the
                    // gate shows the dialog right after the install.
                    store.setCachedChangelog(
                        CachedChangelog(
                            versionName = result.release.versionName,
                            notes = result.release.notes.orEmpty(),
                        ),
                    )
                    stateFlow.value = UpdateState.Idle
                    if (!silent) eventsFlow.tryEmit(UpdateUiEvent.UpToDate)
                }
            ReleaseFetchResult.NotFound -> {
                stateFlow.value = UpdateState.Idle
                if (!silent) eventsFlow.tryEmit(UpdateUiEvent.NotFound)
            }
            ReleaseFetchResult.NotConfigured -> stateFlow.value = UpdateState.Idle
            ReleaseFetchResult.InvalidResponse -> {
                stateFlow.value = UpdateState.Idle
                if (!silent) eventsFlow.tryEmit(UpdateUiEvent.GenericError)
            }
            is ReleaseFetchResult.NetworkError -> {
                stateFlow.value = UpdateState.Idle
                if (!silent) eventsFlow.tryEmit(UpdateUiEvent.NetworkError)
            }
        }
    }

    /** A failed download keeps the release offered (state back to «available»). */
    private fun onDownloaded(
        release: ReleaseInfo,
        result: ApkDownloadResult,
    ) {
        when (result) {
            is ApkDownloadResult.Success -> stateFlow.value = UpdateState.Ready(release, result.file)
            ApkDownloadResult.ChecksumMismatch -> {
                stateFlow.value = UpdateState.Available(release)
                eventsFlow.tryEmit(UpdateUiEvent.ChecksumError)
            }
            is ApkDownloadResult.NetworkError -> {
                stateFlow.value = UpdateState.Available(release)
                eventsFlow.tryEmit(UpdateUiEvent.NetworkError)
            }
        }
    }

    /** True while a check or download is in flight (the re-entrancy guard). */
    private fun isRunning(): Boolean =
        stateFlow.value is UpdateState.Checking || stateFlow.value is UpdateState.Downloading

    /**
     * A release persisted by an earlier startup check re-offers itself until
     * the installed build catches up with it (then it is stale and cleared).
     * The changelog cache and the last-shown marker are deliberately NOT
     * touched: the pending release going stale means that build was installed
     * — exactly when the cached changelog is needed for the «What's new»
     * dialog.
     */
    private fun initialState(): UpdateState {
        val pending = store.pendingRelease()
        val available = pending?.takeIf { UpdatePolicy.isNewer(it.versionCode, installedVersionCode()) }
        if (pending != null && available == null) store.setPendingRelease(null)
        return available?.let { UpdateState.Available(it.toReleaseInfo()) } ?: UpdateState.Idle
    }
}
