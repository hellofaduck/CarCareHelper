package com.carcarehelper.app.ui.settings

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.edit
import androidx.room.Room
import com.carcarehelper.app.CarCareApp
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.settings.SharedPrefsTimelineSettingsStore
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Settings wiring of the "show timeline filters" option: hidden by default,
 * persisted through the app container's real store, and visible as a switch
 * on the Timeline card (same integration pattern as SettingsScreenTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimelineFiltersSettingTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private val context: Context = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        // The toggle persists into the real "timeline_settings" prefs via the
        // app container — start each test from the shipping defaults.
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }
        database =
            Room
                .inMemoryDatabaseBuilder(context, CarCareDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun timelineCard_showsFiltersToggle_offByDefault() {
        seedVehicle()
        setSettingsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Show timeline filters").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule
            .onNodeWithText("Show timeline filters")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOff()
        // The real store still holds the default.
        assertFalse(
            (context.applicationContext as CarCareApp)
                .container.timelineSettingsStore.showTimelineFilters.value,
        )
    }

    @Test
    fun togglingTimelineFilters_updatesContainerStore_andPersistsAcrossInstances() {
        seedVehicle()
        setSettingsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Show timeline filters").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Show timeline filters").performScrollTo().performClick()

        // The write lands on the shared flow; drain the main looper, then the
        // store must report ON and a FRESH instance must read the same value
        // (the whole point of the SharedPreferences-backed store).
        composeRule.waitUntil(WRITE_TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            val containerStore =
                (context.applicationContext as CarCareApp).container.timelineSettingsStore
            containerStore.showTimelineFilters.value &&
                SharedPrefsTimelineSettingsStore(context).showTimelineFilters.value
        }
        composeRule.onNodeWithText("Show timeline filters").assertIsOn()
    }

    private fun setSettingsContent() {
        composeRule.setContent {
            CarCareHelperTheme {
                SettingsScreen(
                    vehicleRepository = vehicleRepository,
                    selectionStore = FakeVehicleSelectionStore(),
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
        const val PREFS_NAME = "timeline_settings"

        /** Generous: Compose + Room warmup under a loaded full-suite run (see TimelineScreenTest). */
        const val TIMEOUT_MILLIS = 30_000L

        /** Budget for the settings WRITE to become observable (see TimelineScreenTest). */
        const val WRITE_TIMEOUT_MILLIS = 30_000L
    }
}
