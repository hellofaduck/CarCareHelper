package com.carcarehelper.app.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.update.CachedChangelog
import com.carcarehelper.app.update.FakeApkDownloader
import com.carcarehelper.app.update.FakeReleaseClient
import com.carcarehelper.app.update.FakeUpdateSettingsStore
import com.carcarehelper.app.update.ReleaseFetchResult
import com.carcarehelper.app.update.ReleaseInfo
import com.carcarehelper.app.update.SharedPrefsUpdateSettingsStore
import com.carcarehelper.app.update.UpdateController
import com.carcarehelper.app.update.UpdateInstaller
import com.carcarehelper.app.update.UpdateSettingsStore
import com.carcarehelper.app.update.installedVersionName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Settings-screen integration of the update card in the single build: the
 * card is always visible, the automatic-updates switch ships OFF and flipping
 * it persists through the SharedPreferences store, and the manual check keeps
 * working in either toggle state (a failed check surfaces as an error
 * snackbar). Clipped release notes grow a «Read more» affordance that opens
 * the full notes in the shared What's-new dialog, and an up-to-date manual
 * check opens the same dialog for the installed version's freshly cached
 * notes (sideloaded installs), marking the version shown on dismissal.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateSettingsScreenTest {
    private val composeRule = createComposeRule()

    private val temp = TemporaryFolder()

    /**
     * The database closes only AFTER the compose rule (and the temp folder)
     * fully finished, so no ViewModel-scope coroutine or uiState collector
     * can start a DB call on a closed database during teardown — same
     * issue-#25 teardown race as TimelineScreenTest. See
     * [CloseRoomAfterComposeRule].
     */
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(CloseRoomAfterComposeRule { if (::database.isInitialized) database else null })
            .around(composeRule)
            .around(temp)

    private val appContext = RuntimeEnvironment.getApplication()
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(appContext, CarCareDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
    }

    @Test
    fun updateCard_isAlwaysVisible_andToggleShipsOff() {
        seedVehicle()
        setSettingsContent(failingController())

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Data").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Update").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Check for updates").performScrollTo().assertIsDisplayed()
        composeRule
            .onNodeWithText(AUTO_TITLE)
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOff()
        composeRule.onNodeWithText(AUTO_SUMMARY).performScrollTo().assertIsDisplayed()
        // And the persisted default really is opt-in (OFF):
        assertEquals(false, SharedPrefsUpdateSettingsStore(appContext).autoUpdateEnabled())
    }

    @Test
    fun autoUpdateToggle_flippingPersistsAcrossStoreInstances() {
        seedVehicle()
        setSettingsContent(failingController())

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(AUTO_TITLE).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(AUTO_TITLE).performScrollTo().performClick()

        composeRule.onNodeWithText(AUTO_TITLE).assertIsOn()
        val persistedOn = SharedPrefsUpdateSettingsStore(appContext).autoUpdateEnabled()
        assertEquals(true, persistedOn)
        // A fresh store instance reads the same persisted value (the flip
        // landed in SharedPreferences, not just in the switch state).
        assertEquals(true, SharedPrefsUpdateSettingsStore(appContext).autoUpdateEnabled())

        composeRule.onNodeWithText(AUTO_TITLE).performClick()

        composeRule.onNodeWithText(AUTO_TITLE).assertIsOff()
        assertEquals(false, SharedPrefsUpdateSettingsStore(appContext).autoUpdateEnabled())
    }

    @Test
    fun checkFailure_showsErrorSnackbar_whileToggleIsOff() {
        seedVehicle()
        setSettingsContent(failingController())

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Check for updates").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Check for updates").performScrollTo().performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule
                .onAllNodesWithText("Network error", substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        assertEquals(false, SharedPrefsUpdateSettingsStore(appContext).autoUpdateEnabled())
    }

    @Test
    fun manualCheck_stillWorks_afterAutoUpdateWasEnabled() {
        seedVehicle()
        setSettingsContent(failingController())

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(AUTO_TITLE).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(AUTO_TITLE).performScrollTo().performClick()
        composeRule.onNodeWithText(AUTO_TITLE).assertIsOn()

        composeRule.onNodeWithText("Check for updates").performScrollTo().performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule
                .onAllNodesWithText("Network error", substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    @Test
    fun longReleaseNotes_readMoreOpensTheFullDialog_thenClosesBackToTheCard() {
        seedVehicle()
        setSettingsContent(foundReleaseController(release(versionCode = 2, notes = LONG_NOTES)))

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Check for updates").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Check for updates").performScrollTo().performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Version 0.2.0 is available").fetchSemanticsNodes().isNotEmpty()
        }
        // The affordance is gated on the measured text overflow, so it lands
        // one layout after the notes — wait for it explicitly.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Read more").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Read more").performScrollTo().performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("What's new").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Version 0.2.0").assertIsDisplayed()
        // Exactly two nodes carry the full display text: the card's clipped
        // line (the clip is visual only) and the dialog body.
        assertEquals(2, composeRule.onAllNodesWithText(LONG_NOTES_DISPLAYED).fetchSemanticsNodes().size)
        composeRule.onAllNodesWithText(TEST_SHA256, substring = true).fetchSemanticsNodes().isEmpty()

        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("What's new").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("Version 0.2.0 is available").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Download").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Read more").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun shortReleaseNotes_showNoReadMoreAffordance() {
        seedVehicle()
        setSettingsContent(foundReleaseController(release(versionCode = 2, notes = "Tire set history")))

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Check for updates").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Check for updates").performScrollTo().performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Download").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onAllNodesWithText("Read more").fetchSemanticsNodes().isEmpty()
        composeRule.onAllNodesWithText("What's new").fetchSemanticsNodes().isEmpty()
    }

    @Test
    fun manualCheck_upToDate_showsTheCachedWhatsNewDialog_andMarksItShownOnDismiss() {
        seedVehicle()
        // Sideloaded scenario: the reported release IS the installed build,
        // so the controller caches its notes right before emitting UpToDate.
        val installed = appContext.installedVersionName()
        val ownNotes = "Sideloaded into $installed: tire set history."
        setSettingsContent(
            foundReleaseController(
                release(versionCode = 1, versionName = installed, notes = ownNotes),
                store = SharedPrefsUpdateSettingsStore(appContext),
            ),
        )

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Check for updates").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Check for updates").performScrollTo().performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("What's new").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(ownNotes).assertIsDisplayed()
        val persisted = SharedPrefsUpdateSettingsStore(appContext)
        assertEquals(
            CachedChangelog(versionName = installed, notes = ownNotes),
            persisted.cachedChangelog(),
        )

        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("What's new").fetchSemanticsNodes().isEmpty()
        }
        // Dismissal marks the version shown through the store — the same
        // marker the AppShell gate writes, so the two hosts dedupe.
        assertEquals(installed, persisted.lastShownChangelogVersion())
    }

    private fun failingController(): UpdateController =
        UpdateController(
            client = FakeReleaseClient(ReleaseFetchResult.NetworkError("connection refused")),
            downloader = FakeApkDownloader(),
            installer = UpdateInstaller(appContext) { },
            store = FakeUpdateSettingsStore(),
            scope = CoroutineScope(SupervisorJob()),
            installedVersionCode = { 1L },
        )

    /** A controller whose check finds exactly [release]. */
    private fun foundReleaseController(
        release: ReleaseInfo,
        // The up-to-date host test passes the REAL store: the screen reads
        // the app container's SharedPrefs store, and production wires the
        // same instance into the controller — so its cache write must land
        // there for the dialog to open.
        store: UpdateSettingsStore = FakeUpdateSettingsStore(),
    ): UpdateController =
        UpdateController(
            client = FakeReleaseClient(ReleaseFetchResult.Found(release)),
            downloader = FakeApkDownloader(),
            installer = UpdateInstaller(appContext) { },
            store = store,
            scope = CoroutineScope(SupervisorJob()),
            installedVersionCode = { 1L },
        )

    private fun release(
        versionCode: Long,
        versionName: String = "0.2.0",
        notes: String?,
    ): ReleaseInfo =
        ReleaseInfo(
            tag = "v$versionName",
            versionCode = versionCode,
            versionName = versionName,
            apkAssetUrl = "https://example.com/CarCareHelper-$versionName-$versionCode.apk",
            apkAssetName = "CarCareHelper-$versionName-$versionCode.apk",
            sha256 = null,
            notes = notes,
        )

    private fun setSettingsContent(updateController: UpdateController) {
        composeRule.setContent {
            CarCareHelperTheme {
                SettingsScreen(
                    vehicleRepository = vehicleRepository,
                    selectionStore = FakeVehicleSelectionStore(),
                    updateController = updateController,
                )
            }
        }
    }

    private fun seedVehicle(): Long =
        runBlocking {
            vehicleRepository.save(
                VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
            )
        }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
        const val AUTO_TITLE = "Automatic updates from GitHub"
        const val AUTO_SUMMARY = "Check for updates once a day"
        const val TEST_SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

        /** Raw release body: more human lines than the card's 4-line clip + the checksum line. */
        val LONG_NOTES =
            """
            Tire set history with seasons and sizes
            Faster CSV import for large archives
            Planned maintenance reminders rebuilt
            Expense categories are now editable

            sha256: $TEST_SHA256

            Backup archives now include tire sets
            Fixed odometer parsing for extra spaces
            Oil service history keeps its own feed
            """.trimIndent()

        /** [LONG_NOTES] as ReleaseNotes.forDisplay renders it: checksum line gone, blank runs collapsed. */
        val LONG_NOTES_DISPLAYED =
            """
            Tire set history with seasons and sizes
            Faster CSV import for large archives
            Planned maintenance reminders rebuilt
            Expense categories are now editable

            Backup archives now include tire sets
            Fixed odometer parsing for extra spaces
            Oil service history keeps its own feed
            """.trimIndent()
    }
}
