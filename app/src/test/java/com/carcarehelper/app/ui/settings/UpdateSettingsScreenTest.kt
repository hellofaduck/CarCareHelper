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
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.update.FakeApkDownloader
import com.carcarehelper.app.update.FakeReleaseClient
import com.carcarehelper.app.update.FakeUpdateSettingsStore
import com.carcarehelper.app.update.ReleaseFetchResult
import com.carcarehelper.app.update.SharedPrefsUpdateSettingsStore
import com.carcarehelper.app.update.UpdateController
import com.carcarehelper.app.update.UpdateInstaller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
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
 * snackbar).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateSettingsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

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

    @After
    fun tearDown() {
        database.close()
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

    private fun failingController(): UpdateController =
        UpdateController(
            client = FakeReleaseClient(ReleaseFetchResult.NetworkError("connection refused")),
            downloader = FakeApkDownloader(),
            installer = UpdateInstaller(appContext) { },
            store = FakeUpdateSettingsStore(),
            scope = CoroutineScope(SupervisorJob()),
            installedVersionCode = { 1L },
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
    }
}
