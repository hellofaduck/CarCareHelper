package com.carcarehelper.app.ui.plan

import android.Manifest
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.TodoItemRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.profile.AttachmentSaver
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The insurance form: the calendar-picker happy path (a fresh form saves with
 * the always-armed end date and no start) plus the pure validation state —
 * the order guard, the custom-name requirement and the cost parse — which the
 * pickers reduced to (the old text-parse END/START cases became unreachable).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InsuranceFormTest {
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

    @Test
    fun save_freshForm_persistsOsagoWithTodayEnd_andArmedStartOpensPicker() {
        runTest { seedVehicle() }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Reminders").fetchSemanticsNodes().isNotEmpty()
        }
        // The to-do section (issue #39) sits between the reminders and the
        // plans and pushed the insurance header just past the fold of the
        // small test screen — bring the action on screen before tapping.
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Add insurance"))
        composeRule.onNodeWithText("Add insurance").performClick()

        // The start date is optional: unarmed by default, the checkbox arms
        // the calendar field (the iOS toggle's Android mirror).
        composeRule.onNodeWithText("Start date").performClick()
        composeRule
            .onNodeWithContentDescription("Start date", substring = true)
            .assertExists()

        // The end picker is always armed, so a fresh form saves right away —
        // no "enter the end date" state exists anymore. The armed start
        // persists today (its default), the end today.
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
        assertEquals("OSAGO", savedPolicies.single().typeName)
        assertEquals(LocalDate.now().toEpochDay(), savedPolicies.single().endEpochDay)
        assertEquals(LocalDate.now().toEpochDay(), savedPolicies.single().startEpochDay)
    }

    @Test
    fun state_startAfterEnd_isRejected() {
        val state = InsuranceFormState(initial = null)
        state.hasStartDate = true
        state.startDate = LocalDate.of(2030, 7, 1)
        state.endDate = LocalDate.of(2030, 6, 30)

        assertNull(state.buildInput())
        assertEquals(InsuranceFormIssue.START_AFTER_END, state.issue)

        // Same day is fine (strict end < start).
        state.endDate = LocalDate.of(2030, 7, 1)
        assertEquals(2030, state.buildInput()?.let { LocalDate.ofEpochDay(it.endEpochDay).year })
        assertNull(state.issue)

        // The unarmed start saves nothing (the checkbox cleared it).
        state.hasStartDate = false
        assertNull(state.buildInput()?.startEpochDay)
    }

    @Test
    fun state_customWithoutName_isRejected() {
        val state = InsuranceFormState(initial = null)
        state.typeOption = InsuranceTypeOption.CUSTOM
        state.customLabel = "   "

        assertNull(state.buildInput())
        assertEquals(InsuranceFormIssue.CUSTOM_LABEL_EMPTY, state.issue)

        state.customLabel = "Touring"
        assertEquals("Touring", state.buildInput()?.typeName)
        assertNull(state.issue)
    }

    @Test
    fun state_costAndEnd_roundTrip() {
        val state = InsuranceFormState(initial = null)
        state.costText = "9,5x"
        assertNull(state.buildInput())
        assertEquals(InsuranceFormIssue.COST_INVALID, state.issue)

        state.costText = " 9500 "
        state.endDate = LocalDate.of(2030, 6, 30)
        val input = state.buildInput()!!
        assertEquals(9_500L, input.cost)
        assertEquals(LocalDate.of(2030, 6, 30).toEpochDay(), input.endEpochDay)
        assertNull(input.notes)
        assertFalse(state.hasStartDate)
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
                            todoItemRepository = TodoItemRepository(database.todoItemDao),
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
