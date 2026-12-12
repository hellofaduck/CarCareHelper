package com.carcarehelper.app.update

import android.content.Intent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * State-machine tests of [UpdateController] with a fake client/downloader
 * (repo pattern): check outcomes, error propagation, download progress →
 * ready, re-entrancy guard and the persisted pending-release restore. Work
 * runs on the test scheduler via the injected scope; events are collected
 * with an unconfined dispatcher so they land immediately.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateControllerTest {
    private val scheduler = TestCoroutineScheduler()
    private val testDispatcher = StandardTestDispatcher(scheduler)
    private val appContext = RuntimeEnvironment.getApplication()

    private val store = FakeUpdateSettingsStore()
    private val startedIntents = mutableListOf<Intent>()
    private val events = mutableListOf<UpdateUiEvent>()

    @Before
    fun setUp() {
        store.setPendingRelease(null)
        startedIntents.clear()
        events.clear()
    }

    @Test
    fun check_findsNewerRelease_showsAvailable_andPersistsPending() =
        runTest(testDispatcher) {
            val controller = createController(FakeReleaseClient(ReleaseFetchResult.Found(release(versionCode = 2))))
            collectEvents(controller)

            controller.checkNow()
            awaitUntil { controller.state.value is UpdateState.Available }

            val available = controller.state.value as UpdateState.Available
            assertEquals(2L, available.release.versionCode)
            assertEquals(2L, store.pendingRelease()?.versionCode)
            assertTrue(store.lastCheckEpochMillis() != null)
        }

    @Test
    fun check_findsNewerRelease_cachesTheChangelog_andPersistsPendingWithNotes() =
        runTest(testDispatcher) {
            val controller = createController(FakeReleaseClient(ReleaseFetchResult.Found(release(versionCode = 2))))
            collectEvents(controller)

            controller.checkNow()
            awaitUntil { controller.state.value is UpdateState.Available }

            assertEquals(
                CachedChangelog(versionName = "0.2.0", notes = "What's new in 0.2.0"),
                store.cachedChangelog(),
            )
            assertEquals("What's new in 0.2.0", store.pendingRelease()?.notes)
        }

    @Test
    fun check_findsNewerReleaseWithoutNotes_cachesEmptyNotes() =
        runTest(testDispatcher) {
            val controller =
                createController(
                    FakeReleaseClient(ReleaseFetchResult.Found(release(versionCode = 2, notes = null))),
                )
            collectEvents(controller)

            controller.checkNow()
            awaitUntil { controller.state.value is UpdateState.Available }

            assertEquals(
                CachedChangelog(versionName = "0.2.0", notes = ""),
                store.cachedChangelog(),
            )
        }

    @Test
    fun check_upToDate_cachesTheInstalledVersionsChangelog_andClearsPending() =
        runTest(testDispatcher) {
            // A sideloaded install (or the transition into the version that
            // introduced the cache) never ran a Found check for its own
            // version — the stale cache below belongs to an older build and
            // must be replaced by the installed version's notes.
            store.setCachedChangelog(CachedChangelog(versionName = "0.1.0", notes = "Old notes"))
            store.setPendingRelease(release(versionCode = 2).toPendingRelease())
            val controller = createController(FakeReleaseClient(ReleaseFetchResult.Found(release(versionCode = 1))))
            collectEvents(controller)

            controller.checkNow()
            awaitUntil { events.contains(UpdateUiEvent.UpToDate) }

            assertEquals(UpdateState.Idle, controller.state.value)
            assertEquals(
                CachedChangelog(versionName = "0.2.0", notes = "What's new in 0.2.0"),
                store.cachedChangelog(),
            )
            assertEquals(null, store.pendingRelease())
        }

    @Test
    fun check_findsInstalledRelease_emitsUpToDate_andClearsPending() =
        runTest(testDispatcher) {
            store.setPendingRelease(release(versionCode = 2).toPendingRelease())
            val controller = createController(FakeReleaseClient(ReleaseFetchResult.Found(release(versionCode = 1))))
            collectEvents(controller)

            controller.checkNow()
            awaitUntil { events.contains(UpdateUiEvent.UpToDate) }

            assertEquals(UpdateState.Idle, controller.state.value)
            assertEquals(null, store.pendingRelease())
        }

    @Test
    fun check_notFound_emitsNotFoundEvent() =
        runTest(testDispatcher) {
            val controller = createController(FakeReleaseClient(ReleaseFetchResult.NotFound))
            collectEvents(controller)

            controller.checkNow()
            awaitUntil { events.contains(UpdateUiEvent.NotFound) }

            assertEquals(UpdateState.Idle, controller.state.value)
        }

    @Test
    fun check_networkError_emitsNetworkErrorEvent() =
        runTest(testDispatcher) {
            val controller =
                createController(FakeReleaseClient(ReleaseFetchResult.NetworkError("connection refused")))
            collectEvents(controller)

            controller.checkNow()
            awaitUntil { events.contains(UpdateUiEvent.NetworkError) }

            assertEquals(UpdateState.Idle, controller.state.value)
        }

    @Test
    fun check_invalidResponse_emitsGenericErrorEvent() =
        runTest(testDispatcher) {
            val controller = createController(FakeReleaseClient(ReleaseFetchResult.InvalidResponse))
            collectEvents(controller)

            controller.checkNow()
            awaitUntil { events.contains(UpdateUiEvent.GenericError) }

            assertEquals(UpdateState.Idle, controller.state.value)
        }

    @Test
    fun reEntrancy_whileACheckRuns_theSecondIsIgnored() =
        runTest(testDispatcher) {
            val gate = CompletableDeferred<Unit>()
            val client = FakeReleaseClient(ReleaseFetchResult.Found(release(versionCode = 2)), gate)
            val controller = createController(client)
            collectEvents(controller)

            controller.checkNow()
            awaitUntil { client.fetchCount == 1 }
            assertTrue(controller.state.value is UpdateState.Checking)

            controller.checkNow()
            scheduler.advanceUntilIdle()

            assertEquals(1, client.fetchCount)
            gate.complete(Unit)
            awaitUntil { controller.state.value is UpdateState.Available }
        }

    @Test
    fun download_progressesToReady_andInstallHandsTheFileToTheSystemInstaller() =
        runTest(testDispatcher) {
            val controller = createController(FakeReleaseClient(ReleaseFetchResult.Found(release(versionCode = 2))))
            collectEvents(controller)
            controller.checkNow()
            awaitUntil { controller.state.value is UpdateState.Available }

            controller.download()
            awaitUntil { controller.state.value is UpdateState.Ready }
            controller.install()

            assertEquals(1, startedIntents.size)
        }

    @Test
    fun download_checksumFailure_returnsToAvailable_andEmitsChecksumError() =
        runTest(testDispatcher) {
            val downloader = FakeApkDownloader(ApkDownloadResult.ChecksumMismatch)
            val client = FakeReleaseClient(ReleaseFetchResult.Found(release(versionCode = 2)))
            val controller = createController(client, downloader)
            collectEvents(controller)
            controller.checkNow()
            awaitUntil { controller.state.value is UpdateState.Available }

            controller.download()
            awaitUntil { events.contains(UpdateUiEvent.ChecksumError) }

            assertEquals(UpdateState.Available::class, controller.state.value::class)
        }

    @Test
    fun download_networkFailure_returnsToAvailable_andEmitsNetworkError() =
        runTest(testDispatcher) {
            val downloader = FakeApkDownloader(ApkDownloadResult.NetworkError("broken pipe"))
            val client = FakeReleaseClient(ReleaseFetchResult.Found(release(versionCode = 2)))
            val controller = createController(client, downloader)
            collectEvents(controller)
            controller.checkNow()
            awaitUntil { controller.state.value is UpdateState.Available }

            controller.download()
            awaitUntil { events.contains(UpdateUiEvent.NetworkError) }

            assertEquals(UpdateState.Available::class, controller.state.value::class)
        }

    @Test
    fun persistedPendingRelease_restoresTheAvailableState_whenNewerThanInstalled() {
        store.setPendingRelease(release(versionCode = 2).toPendingRelease())

        val controller = createRestoredController(installedVersionCode = 1L)

        val available = controller.state.value as UpdateState.Available
        assertEquals(2L, available.release.versionCode)
        // The notes survive process death with the pending release.
        assertEquals("What's new in 0.2.0", available.release.notes)
    }

    @Test
    fun persistedPendingRelease_staleAfterUpdate_isCleared() {
        store.setPendingRelease(release(versionCode = 2).toPendingRelease())

        val controller = createRestoredController(installedVersionCode = 2L)

        assertEquals(UpdateState.Idle, controller.state.value)
        assertEquals(null, store.pendingRelease())
    }

    @Test
    fun startupCheck_isSilent_emitsNoEvents_evenWhenNothingNew() =
        runTest(testDispatcher) {
            val controller = createController(FakeReleaseClient(ReleaseFetchResult.Found(release(versionCode = 1))))
            collectEvents(controller)

            controller.runStartupCheck()
            scheduler.advanceUntilIdle()

            assertEquals(UpdateState.Idle, controller.state.value)
            assertTrue(events.isEmpty())
        }

    @Test
    fun startupCheck_upToDate_stillCachesTheInstalledVersionsChangelog_silently() =
        runTest(testDispatcher) {
            // The silent check has no same-launch host (the shell gate has
            // already evaluated), so the cached notes surface on the NEXT
            // launch via the gate — the accepted trade for sideloaded updates.
            val controller = createController(FakeReleaseClient(ReleaseFetchResult.Found(release(versionCode = 1))))
            collectEvents(controller)

            controller.runStartupCheck()
            scheduler.advanceUntilIdle()

            assertTrue(events.isEmpty())
            assertEquals(
                CachedChangelog(versionName = "0.2.0", notes = "What's new in 0.2.0"),
                store.cachedChangelog(),
            )
        }

    @Test
    fun startupCheck_stillPersistsFoundReleases_silently() =
        runTest(testDispatcher) {
            val controller = createController(FakeReleaseClient(ReleaseFetchResult.Found(release(versionCode = 2))))
            collectEvents(controller)

            controller.runStartupCheck()
            awaitUntil { controller.state.value is UpdateState.Available }

            assertTrue(events.isEmpty())
            assertEquals(2L, store.pendingRelease()?.versionCode)
        }

    private fun TestScope.createController(
        client: ReleaseClient,
        downloader: ApkDownloader = FakeApkDownloader(),
        installedVersionCode: Long = 1L,
    ): UpdateController =
        UpdateController(
            client = client,
            downloader = downloader,
            installer = UpdateInstaller(appContext) { intent -> startedIntents += intent },
            store = store,
            // A plain scope over the test dispatcher (NOT backgroundScope —
            // its work only runs while the test body is suspended): the
            // awaitUntil helper drives the scheduler deterministically.
            scope = CoroutineScope(SupervisorJob() + testDispatcher),
            installedVersionCode = { installedVersionCode },
        )

    /**
     * Controller for [UpdateState] restore assertions outside runTest — the
     * scope is never used (nothing launches just by constructing).
     */
    private fun createRestoredController(installedVersionCode: Long): UpdateController =
        UpdateController(
            client = FakeReleaseClient(ReleaseFetchResult.NotFound),
            downloader = FakeApkDownloader(),
            installer = UpdateInstaller(appContext) { intent -> startedIntents += intent },
            store = store,
            scope = CoroutineScope(SupervisorJob()),
            installedVersionCode = { installedVersionCode },
        )

    private fun TestScope.collectEvents(controller: UpdateController) {
        // Unconfined: subscribes immediately, before any action runs.
        CoroutineScope(UnconfinedTestDispatcher(scheduler)).launch {
            controller.events.collect { event -> events += event }
        }
    }

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MILLIS
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out waiting for the update flow" }
            scheduler.advanceUntilIdle()
            if (condition()) break
            Thread.sleep(SLEEP_MILLIS)
        }
    }

    private fun release(
        versionCode: Long,
        versionName: String = "0.2.0",
        notes: String? = "What's new in $versionName",
    ): ReleaseInfo =
        ReleaseInfo(
            tag = "v$versionName",
            versionCode = versionCode,
            versionName = versionName,
            apkAssetUrl = "https://example.com/CarCareHelper-$versionName-$versionCode.apk",
            apkAssetName = "CarCareHelper-$versionName-$versionCode.apk",
            sha256 = TEST_SHA256,
            notes = notes,
        )

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
        const val SLEEP_MILLIS = 10L
        const val TEST_SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}
