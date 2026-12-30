package com.carcarehelper.app.ui.plan

import android.Manifest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceParams
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceParams
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.TodoItemRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.notifications.SharedPrefsReminderDecisionStore
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.profile.AttachmentSaver
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
 * What a reminder on the Plan tab lets the user do: dismiss it, snooze it to
 * a chosen day, get it back from the hidden list, and open the very thing it
 * is about — a part card, a policy or a maintenance plan — for editing.
 * Decisions go through the real SharedPreferences store, as in the app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanReminderActionsTest {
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
    private lateinit var partRepository: PartRepository
    private lateinit var odometerRepository: OdometerRepository
    private lateinit var insuranceRepository: InsuranceRepository
    private lateinit var plannedMaintenanceRepository: PlannedMaintenanceRepository
    private lateinit var decisionStore: SharedPrefsReminderDecisionStore

    /** Reminders whose notification the tab asked to clear. */
    private val cancelled = mutableListOf<Reminder>()

    private var vehicleId = 0L

    @Before
    fun setUp() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        database =
            Room
                .inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CarCareDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
        partRepository = PartRepository(database.partDao())
        odometerRepository = OdometerRepository(database.odometerDao())
        insuranceRepository = InsuranceRepository(database.insuranceDao())
        plannedMaintenanceRepository = PlannedMaintenanceRepository(database.plannedMaintenanceDao())
        decisionStore = SharedPrefsReminderDecisionStore(RuntimeEnvironment.getApplication())
        runTest {
            vehicleId =
                vehicleRepository.save(
                    VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
                )
            odometerRepository.add(
                OdometerEntryParams(vehicleId = vehicleId, epochDay = LocalDate.now().toEpochDay(), km = 108_500),
            )
        }
    }

    @Test
    fun dismiss_hidesTheReminder_clearsItsNotification_andItCanBeRestored() {
        runTest { savePart(name = "Engine oil", installedKm = 100_000) }
        setPlanContent()
        waitFor("Engine oil")

        composeRule.onNodeWithText("Dismiss").performClick()

        waitFor("All under control")
        waitFor("Hidden reminders (1)")
        assertEquals("part:1", decisionStore.all().keys.single())
        assertEquals("part:1:APPROACHING", cancelled.single().key)

        // The hidden list opens on request and gives the reminder back.
        composeRule.onNodeWithText("Hidden reminders (1)").performClick()
        composeRule.onNodeWithText("Restore").performScrollTo().performClick()

        waitFor("Engine oil")
        assertTrue(decisionStore.all().isEmpty())
    }

    @Test
    fun snooze_keepsTheReminderQuietThroughTheChosenDay() {
        runTest { savePart(name = "Engine oil", installedKm = 100_000) }
        setPlanContent()
        waitFor("Engine oil")

        composeRule.onNodeWithText("Snooze…").performClick()
        dialogText("Snooze until…").assertIsDisplayed()
        // The calendar opens on tomorrow; confirming as is snoozes through tomorrow.
        dialogText("Snooze").performClick()

        waitFor("Hidden reminders (1)")
        val decision = decisionStore.all().getValue("part:1")
        assertEquals(false, decision.dismissed)
        assertEquals(LocalDate.now().plusDays(1).toEpochDay(), decision.untilEpochDay)
    }

    @Test
    fun tappingAPartReminder_opensItsCard_andTheEditCounts() {
        runTest { savePart(name = "Engine oil", installedKm = 100_000) }
        setPlanContent()
        waitFor("Engine oil")

        composeRule.onNodeWithText("Engine oil").performClick()
        dialogText("Edit part").assertIsDisplayed()
        // A longer service life: 8,500 of 20,000 km is nothing to remind about.
        composeRule.onNodeWithText("Interval, km (optional)").performTextReplacement("20000")
        dialogText("Save").performClick()

        waitFor("All under control")
        runTest {
            val part = partRepository.getAll().single()
            assertEquals(20_000, part.intervalKm)
            assertEquals(PartStatus.ACTIVE, part.status)
        }
    }

    @Test
    fun tappingAnInsuranceReminder_opensThePolicy() {
        runTest {
            insuranceRepository.save(
                InsuranceParams(
                    vehicleId = vehicleId,
                    typeName = "OSAGO",
                    insurer = "Ingos",
                    endEpochDay =
                        LocalDate.now().toEpochDay() + 10,
                ),
            )
        }
        setPlanContent()
        waitFor("Days left: 10")

        // The reminder card carries the policy's display name (ОСАГО in EN too).
        composeRule.onAllNodesWithText("ОСАГО")[0].performClick()

        waitFor("Policy")
        dialogText("Policy").assertIsDisplayed()
    }

    @Test
    fun tappingAPlan_opensTheEditForm_andKeepsTheRow() {
        runTest {
            plannedMaintenanceRepository.save(
                PlannedMaintenanceParams(
                    vehicleId = vehicleId,
                    title = "ТО-5",
                    dueEpochDay = LocalDate.now().plusDays(60).toEpochDay(),
                    dueKm = 130_000,
                    status = PlannedMaintenanceStatus.PLANNED,
                ),
            )
        }
        setPlanContent()
        waitFor("ТО-5")

        composeRule.onNodeWithText("ТО-5").performClick()
        dialogText("Edit plan").assertIsDisplayed()
        composeRule.onNode(hasText("Title") and hasText("ТО-5")).performTextReplacement("ТО-6")
        dialogText("Save").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Edit plan").fetchSemanticsNodes().isEmpty()
        }
        runTest {
            val plan = plannedMaintenanceRepository.getAll().single()
            assertEquals("ТО-6", plan.title)
            assertEquals(130_000, plan.dueKm)
            assertEquals(PlannedMaintenanceStatus.PLANNED, plan.status)
        }
    }

    @Test
    fun overduePartAndExpiredPolicy_carryTheSameOverdueChip() {
        runTest {
            savePart(name = "Old oil", installedKm = 90_000)
            insuranceRepository.save(
                InsuranceParams(
                    vehicleId = vehicleId,
                    typeName = "KASKO",
                    endEpochDay =
                        LocalDate.now().toEpochDay() - 2,
                ),
            )
        }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Overdue").fetchSemanticsNodes().size >= 2
        }
    }

    private suspend fun savePart(
        name: String,
        installedKm: Int,
    ) {
        partRepository.save(
            PartParams(
                vehicleId = vehicleId,
                name = name,
                installedEpochDay = LocalDate.now().minusDays(300).toEpochDay(),
                installedKm = installedKm,
                intervalKm = 10_000,
                status = PartStatus.ACTIVE,
            ),
        )
    }

    private fun setPlanContent() {
        composeRule.setContent {
            CarCareHelperTheme {
                PlanScreen(
                    dependencies =
                        PlanDependencies(
                            vehicleRepository = vehicleRepository,
                            selectionStore = FakeVehicleSelectionStore(),
                            partRepository = partRepository,
                            odometerRepository = odometerRepository,
                            insuranceRepository = insuranceRepository,
                            plannedMaintenanceRepository = plannedMaintenanceRepository,
                            todoItemRepository = TodoItemRepository(database.todoItemDao),
                            servicePresetRepository = ServicePresetRepository(database.servicePresetDao()),
                            attachmentRepository = AttachmentRepository(database.attachmentDao()),
                            attachmentSaver = AttachmentSaver { _, _, _ -> null },
                            decisionStore = decisionStore,
                            cancelReminderNotification = { cancelled += it },
                        ),
                )
            }
        }
    }

    /** A text inside the open dialog — the screen behind it can carry the same label. */
    private fun dialogText(text: String): SemanticsNodeInteraction =
        composeRule.onNode(hasText(text) and hasAnyAncestor(isDialog()), useUnmergedTree = true)

    private fun waitFor(text: String) {
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
