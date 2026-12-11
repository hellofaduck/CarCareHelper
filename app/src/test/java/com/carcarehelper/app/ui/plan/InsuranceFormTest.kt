package com.carcarehelper.app.ui.plan

import android.Manifest
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.InsuranceType
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.ui.profile.AttachmentSaver
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Validation and happy path of the insurance form: the end date is required,
 * the start date must not be after the end date, and a valid policy lands in
 * the «Страховки» section.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InsuranceFormTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var insuranceRepository: InsuranceRepository

    @Before
    fun setUp() {
        // These tests cover plan/insurance flows. Allow notifications so the
        // "reminders are off" card does not push their rows below the fold of
        // the small test screen (covered by its own tests).
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        database =
            Room
                .inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    CarCareDatabase::class.java,
                ).allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
        insuranceRepository = InsuranceRepository(database.insuranceDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun save_requiresEndDate_andRejectsStartAfterEnd() {
        runTest { seedVehicle() }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Add insurance").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Add insurance").performClick()

        // Empty form: end date is required. The message may sit below the
        // dialog fold, so existence (not display) is asserted.
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNodeWithText("Enter the end date").assertExists()

        // Start after end: rejected with the order message (shown under both
        // date fields).
        composeRule.onNodeWithText("Start date (YYYY-MM-DD)").performTextInput("2030-07-01")
        composeRule.onNodeWithText("End date (YYYY-MM-DD)").performTextInput("2030-06-30")
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onAllNodesWithText("Start must not be after end")[0].assertExists()

        // Fixed order: saves and the dialog closes; the row then shows the
        // policy type (the row may sit below the fold, so existence is checked).
        composeRule.onNodeWithText("Insurer").performTextInput("Ingosstrakh")
        composeRule.onNodeWithText("Start date (YYYY-MM-DD)").performTextReplacement("2030-01-01")
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNodeWithText("New policy").assertDoesNotExist()
        // The empty hint disappears as soon as the Room flow re-emits with
        // the saved policy — unlike the row itself, this is independent of
        // where the section sits in the scrolling list.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("No policies yet").fetchSemanticsNodes().isEmpty()
        }
        val savedPolicies = runBlocking { insuranceRepository.observeForVehicle(VEHICLE_ID).first() }
        assertEquals("policy persisted", 1, savedPolicies.size)
        assertEquals(InsuranceType.OSAGO, savedPolicies.single().type)
    }

    private fun setPlanContent() {
        composeRule.setContent {
            CarCareHelperTheme {
                PlanScreen(
                    dependencies =
                        PlanDependencies(
                            vehicleRepository = vehicleRepository,
                            selectionStore = FakeVehicleSelectionStore(),
                            partRepository = PartRepository(database.partDao()),
                            odometerRepository = OdometerRepository(database.odometerDao()),
                            insuranceRepository = insuranceRepository,
                            plannedMaintenanceRepository =
                                PlannedMaintenanceRepository(database.plannedMaintenanceDao()),
                            servicePresetRepository = ServicePresetRepository(database.servicePresetDao()),
                            attachmentRepository = AttachmentRepository(database.attachmentDao()),
                            attachmentSaver = AttachmentSaver { _, _, _ -> null },
                        ),
                )
            }
        }
    }

    private suspend fun seedVehicle() {
        vehicleRepository.save(
            VehicleParams(
                name = "Daily",
                make = "Toyota",
                model = "Corolla",
                createdAtEpochDay = 20_000,
            ),
        )
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
        const val VEHICLE_ID = 1L
    }
}
