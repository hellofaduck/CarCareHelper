package com.carcarehelper.app.ui.shell

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.carcarehelper.app.CarCareApp
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.PlannedMaintenanceParams
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Compose UI tests for the vehicle switcher on top of the real app shell with
 * the app container's own repositories (Robolectric gives each test fresh
 * storage): the dropdown lists the garage, switching re-targets every
 * per-vehicle tab, the pencil opens the profile dialog of the selected
 * vehicle, and "+ Add vehicle" selects the freshly created one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VehicleSwitcherTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: CarCareApp

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication() as CarCareApp
        // This suite tests vehicle switching, not the notification permission:
        // allow notifications so the "reminders are off" card does not push
        // the plan rows below the fold of the small test screen.
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun switcher_showsSelectedVehicleName_andDropdownListsAllVehicles() {
        runBlocking { seedGarage() }

        composeRule.setContent { CarCareHelperTheme { AppShell() } }

        // Unset selection falls back to the first vehicle (switcher anchor +
        // timeline hero both show the name).
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Daily").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithContentDescription("Choose vehicle").performClick()
        // "Winter" only exists inside the open menu while "Daily" is selected.
        composeRule.onNodeWithText("Winter").assertIsDisplayed()
        composeRule.onNodeWithText("+ Add vehicle").assertIsDisplayed()
    }

    @Test
    fun tappingAnotherVehicle_switchesAllTabs() {
        runBlocking { seedGarage() }

        composeRule.setContent { CarCareHelperTheme { AppShell() } }

        // Timeline starts on the first vehicle's data.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil change A").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithContentDescription("Choose vehicle").performClick()
        composeRule.onNodeWithText("Winter").performClick()

        // The timeline re-targets the newly selected vehicle.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Tire swap B").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Tire swap B").assertIsDisplayed()
        assertEquals(SECOND_ID, app.container.vehicleSelectionStore.selection.value)

        // So does the Plan tab when opened after the switch. The overdue plan
        // shows twice: once as a plan reminder card, once in the plans list —
        // assert the first node instead of the single-text one.
        composeRule.onNodeWithText("Plan").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Plan item B").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("Plan item B")[0].assertIsDisplayed()
        composeRule.onNodeWithText("Plan item A").assertDoesNotExist()
    }

    @Test
    fun pencil_opensProfileDialogOfSelectedVehicle() {
        runBlocking { seedGarage() }
        app.container.vehicleSelectionStore.setSelectedVehicleId(SECOND_ID)

        composeRule.setContent { CarCareHelperTheme { AppShell() } }

        // The pencil stays disabled until the garage loads.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Winter").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Edit vehicle profile").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Vehicle profile").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Vehicle profile").assertIsDisplayed()
        // The form is prefilled with the SELECTED vehicle's own data. It loads
        // asynchronously after the switch, so wait for it instead of racing it.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("WINTERVIN").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("WINTERVIN").assertExists()
        // The card dialog ends at the СТС documents; the statistics moved to
        // their own screen behind the bar-chart button.
        composeRule.onNodeWithText("Documents").assertExists()
        composeRule.onNodeWithText("Total spend").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("Open statistics").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Statistics").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil level checks").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Total spend").assertExists()
    }

    @Test
    fun addVehicleViaDropdown_switchesSelectionToNewVehicle() {
        composeRule.setContent { CarCareHelperTheme { AppShell() } }

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("No car").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Choose vehicle").performClick()
        composeRule.onNodeWithText("+ Add vehicle").performClick()
        composeRule.onNodeWithText("New car").assertIsDisplayed()
        composeRule.onNodeWithText("Name (optional)").performTextInput("Third")
        composeRule.onNodeWithText("Make").performTextInput("Toyota")
        composeRule.onNodeWithText("Model").performTextInput("Corolla")
        composeRule.onNodeWithText("Save").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Third").fetchSemanticsNodes().isNotEmpty()
        }
        val selectedId = app.container.vehicleSelectionStore.selection.value
        assertNotNull(selectedId)
        val saved = runBlocking { app.container.vehicleRepository.getById(selectedId!!) }
        assertEquals("Third", saved?.name)
    }

    private suspend fun seedGarage() {
        val container = app.container
        val firstId =
            container.vehicleRepository.save(
                VehicleParams(
                    name = "Daily",
                    make = "Toyota",
                    model = "Corolla",
                    createdAtEpochDay = 20_000,
                ),
            )
        val secondId =
            container.vehicleRepository.save(
                VehicleParams(
                    name = "Winter",
                    make = "Volga",
                    model = "Sigma",
                    vin = "WINTERVIN",
                    createdAtEpochDay = 20_050,
                ),
            )
        assertEquals(FIRST_ID, firstId)
        assertEquals(SECOND_ID, secondId)
        container.operationRepository.save(
            OperationParams(
                vehicleId = firstId,
                epochDay = 20_100,
                odometerKm = 120_000,
                category = OperationCategory.MAINTENANCE,
                title = "Oil change A",
            ),
        )
        container.operationRepository.save(
            OperationParams(
                vehicleId = secondId,
                epochDay = 20_100,
                odometerKm = 90_000,
                category = OperationCategory.TIRE_SERVICE,
                title = "Tire swap B",
                totalCost = 2_000,
            ),
        )
        container.plannedMaintenanceRepository.save(
            PlannedMaintenanceParams(vehicleId = firstId, title = "Plan item A", dueEpochDay = 20_200),
        )
        container.plannedMaintenanceRepository.save(
            PlannedMaintenanceParams(vehicleId = secondId, title = "Plan item B", dueEpochDay = 20_200),
        )
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
        const val FIRST_ID = 1L
        const val SECOND_ID = 2L
    }
}
