package com.carcarehelper.app.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import com.carcarehelper.app.CarCareApp
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.CurrencySetting
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.settings.ThemeSetting
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Compose UI tests for the Settings tab: the three app-level cards render and
 * picking "Dark" on the full screen updates the app container's real theme
 * store (same integration pattern as the former AppearanceSectionTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsScreenTest {
    private val composeRule = createComposeRule()

    /**
     * The database closes only AFTER the compose rule fully finished, so no
     * ViewModel-scope coroutine or uiState collector can start a DB call on a
     * closed database during teardown — same issue-#25 teardown race as
     * TimelineScreenTest. See [CloseRoomAfterComposeRule].
     */
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(CloseRoomAfterComposeRule { if (::database.isInitialized) database else null })
            .around(composeRule)

    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CarCareDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
    }

    @Test
    fun settingsTab_showsTheThreeCards() {
        seedVehicle()
        setSettingsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Appearance").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Settings").assertIsDisplayed()
        composeRule.onNodeWithText("Backup").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Data").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Appearance").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Import data").performScrollTo().assertIsEnabled()
    }

    @Test
    fun tappingDark_onFullSettingsScreen_updatesContainerStore() {
        seedVehicle()
        setSettingsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Dark").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Dark").performScrollTo().performClick()

        val containerStore = (RuntimeEnvironment.getApplication() as CarCareApp).container.themeSettingsStore
        assertEquals(ThemeSetting.DARK, containerStore.setting.value)
        composeRule.onNodeWithText("Dark").assertIsSelected()
    }

    @Test
    fun togglingOdometerChanges_onFullSettingsScreen_updatesContainerStore() {
        seedVehicle()
        setSettingsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Show odometer changes").fetchSemanticsNodes().isNotEmpty()
        }
        // On by default (absent key = true).
        composeRule.onNodeWithText("Show odometer changes").performScrollTo().assertIsOn()
        composeRule.onNodeWithText("Show odometer changes").performClick()

        val containerStore = (RuntimeEnvironment.getApplication() as CarCareApp).container.timelineSettingsStore
        assertEquals(false, containerStore.showOdometerChanges.value)
        composeRule.onNodeWithText("Show odometer changes").assertIsOff()
    }

    @Test
    fun pickingCurrency_onFullSettingsScreen_updatesContainerStore() {
        seedVehicle()
        setSettingsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(CURRENCY_RUB_LABEL).fetchSemanticsNodes().isNotEmpty()
        }
        // The card sits at the very bottom of the scrollable column: scroll
        // the read-only field itself into view, then open the picker and
        // choose EUR (unique while the menu is open — the field still shows
        // the old "RUB ₽" and the menu repeats it, but not "EUR €").
        composeRule.onNodeWithText(CURRENCY_RUB_LABEL).performScrollTo().performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("EUR €").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("EUR €").performClick()

        val containerStore = (RuntimeEnvironment.getApplication() as CarCareApp).container.currencySettingsStore
        assertEquals(CurrencySetting.EUR, containerStore.currency.value)
        composeRule.onNodeWithText("EUR €").assertIsDisplayed()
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
        const val TIMEOUT_MILLIS = 10_000L

        /** The default picker value — the invariant "code symbol" pair. */
        const val CURRENCY_RUB_LABEL = "RUB ₽"
    }
}
