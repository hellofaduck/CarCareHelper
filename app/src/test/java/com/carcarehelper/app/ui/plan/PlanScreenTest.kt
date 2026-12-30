package com.carcarehelper.app.ui.plan

import android.Manifest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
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
import com.carcarehelper.app.data.repository.ServicePresetParams
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.TodoItemParams
import com.carcarehelper.app.data.repository.TodoItemRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.profile.AttachmentSaver
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.ui.timeline.formatEpochDay
import com.carcarehelper.app.ui.timeline.formatNumber
import kotlinx.coroutines.flow.first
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
 * Compose UI tests for the Plan tab with repositories backed by an in-memory
 * Room database: reminder cards, the plan form and mark-done behavior.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanScreenTest {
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
    private lateinit var servicePresetRepository: ServicePresetRepository
    private lateinit var attachmentRepository: AttachmentRepository
    private lateinit var todoItemRepository: TodoItemRepository

    private val fakeAttachmentSaver = AttachmentSaver { _, _, _ -> null }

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
        partRepository = PartRepository(database.partDao())
        odometerRepository = OdometerRepository(database.odometerDao())
        insuranceRepository = InsuranceRepository(database.insuranceDao())
        plannedMaintenanceRepository = PlannedMaintenanceRepository(database.plannedMaintenanceDao())
        servicePresetRepository = ServicePresetRepository(database.servicePresetDao())
        attachmentRepository = AttachmentRepository(database.attachmentDao())
        todoItemRepository = TodoItemRepository(database.todoItemDao)
    }

    @Test
    fun remindersSection_showsWornPartCardAndInsuranceDaysLeft() {
        runTest { seedVehicleWithWornPartAndExpiringInsurance() }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Engine oil").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Engine oil").assertIsDisplayed()
        composeRule.onNodeWithText("Soon").assertIsDisplayed()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Days left: 10").fetchSemanticsNodes().isNotEmpty()
        }
        // The badge appears twice: on the reminder card and on the policy row.
        composeRule.onAllNodesWithText("Days left: 10")[0].assertIsDisplayed()
    }

    @Test
    fun remindersSection_showsAllUnderControl_whenNothingPending() {
        runTest { seedVehicle() }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("All under control").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("All under control").assertIsDisplayed()
    }

    @Test
    fun planForm_savesNewItem_andMarkDoneRemovesIt() {
        runTest { seedVehicle() }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("+ Plan").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("+ Plan").performClick()
        composeRule.onNodeWithText("Title").performTextInput("Major service")
        composeRule.onNodeWithText("Save").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Major service").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Major service").assertIsDisplayed()

        // Same card-affordance race as the done_replan guard below: the title
        // lands before the «Done» button is semantically available.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Done").fetchSemanticsNodes().isNotEmpty()
        }
        // «Готово» asks first; cancel keeps the plan exactly as it was.
        composeRule.onNodeWithText("Done").performClick()
        dialogText("Plan completed").assertIsDisplayed()
        dialogText("Cancel").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Plan completed").fetchSemanticsNodes().isEmpty()
        }
        runTest {
            assertEquals(
                PlannedMaintenanceStatus.PLANNED,
                plannedMaintenanceRepository.getAll().single().status,
            )
        }

        // «Удалить» finishes the plan: the row goes DONE and leaves the tab.
        composeRule.onNodeWithText("Done").performClick()
        dialogText("Delete").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Major service").fetchSemanticsNodes().isEmpty()
        }
        runTest {
            val plan = plannedMaintenanceRepository.getAll().single()
            assertEquals(PlannedMaintenanceStatus.DONE, plan.status)
            val open =
                plannedMaintenanceRepository.observeOpenForVehicle(vehicleId = VEHICLE_ID).first()
            assertTrue(open.isEmpty())
        }
    }

    @Test
    fun done_replan_finishesThePlan_andSchedulesTheSameWorksForTheNextHorizon() {
        runTest {
            val vehicleId = seedVehicle()
            odometerRepository.add(
                OdometerEntryParams(vehicleId = vehicleId, epochDay = LocalDate.now().toEpochDay(), km = 108_500),
            )
            plannedMaintenanceRepository.save(
                PlannedMaintenanceParams(
                    vehicleId = vehicleId,
                    title = "ТО-5",
                    dueEpochDay = LocalDate.now().plusDays(30).toEpochDay(),
                    dueKm = 130_000,
                    status = PlannedMaintenanceStatus.PLANNED,
                ),
            )
        }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("ТО-5").fetchSemanticsNodes().isNotEmpty()
        }
        // The to-do section (issue #39) pushed the plan card near the fold of
        // the small test screen: the button row may sit below it, and a click
        // injects at coordinates — bring the row on screen first. «To
        // calendar» is the row's lowest text (the card has a due date).
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("To calendar"))
        // The card's title composes before its action buttons are semantically
        // available (CI flake: AssertionError at :208 — "Done" not found right
        // after the title wait passed), so wait for the button itself.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Done").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Done").performClick()
        dialogText("Plan completed").assertIsDisplayed()

        dialogText("Replan").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Plan completed").fetchSemanticsNodes().isEmpty()
        }
        runTest {
            // The finished plan went DONE; the copy is PLANNED with the same
            // works, due one horizon later on both dimensions (finished 30
            // days early, 21,500 km before its due reading).
            val plans = plannedMaintenanceRepository.getAll().sortedBy { it.id }
            assertEquals(
                listOf(PlannedMaintenanceStatus.DONE, PlannedMaintenanceStatus.PLANNED),
                plans.map { it.status },
            )
            val copy = plans[1]
            assertEquals("ТО-5", copy.title)
            assertEquals(LocalDate.now().plusDays(60).toEpochDay(), copy.dueEpochDay)
            assertEquals(151_500, copy.dueKm)
        }
        // The replanned card is on screen with its shifted due date (the card
        // subtitle joins the date with the due km, so match by substring).
        val replannedDueDate = formatEpochDay(LocalDate.now().plusDays(60).toEpochDay())
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(replannedDueDate, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun presetDialog_createsPresetShownInPickerList() {
        runTest { seedVehicle() }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("+ Plan").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("+ Plan").performClick()
        composeRule.onNodeWithText("Preset").performClick()
        composeRule.onNodeWithText("New preset…").performClick()
        composeRule.onNodeWithText("Name").performTextInput("Гараж на Садовой")
        composeRule.onNodeWithText("Save").performClick()

        // The plan form reopens; open the preset picker and find the new preset.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Preset").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Preset").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Гараж на Садовой").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Гараж на Садовой").assertIsDisplayed()
    }

    @Test
    fun plannedItem_deleteIcon_confirmDeletesPlan() {
        runTest {
            val vehicleId = seedVehicle()
            plannedMaintenanceRepository.save(
                PlannedMaintenanceParams(
                    vehicleId = vehicleId,
                    title = "Major service",
                    dueEpochDay = LocalDate.now().plusDays(30).toEpochDay(),
                ),
            )
        }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Major service").fetchSemanticsNodes().isNotEmpty()
        }
        // Delete is a distinct header icon, separate from the status buttons;
        // it lands with the card's affordances, after its title — wait for it
        // (same race as the «Done» guards above).
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithContentDescription("Delete plan").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Delete plan").performClick()
        composeRule.onNodeWithText("Delete?").assertIsDisplayed()
        composeRule.onNodeWithText("Delete").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Major service").fetchSemanticsNodes().isEmpty()
        }
        runTest {
            assertTrue(plannedMaintenanceRepository.getAll().isEmpty())
        }
    }

    @Test
    fun insuranceEditor_deleteButton_confirmDeletesPolicy() {
        runTest {
            val vehicleId = seedVehicle()
            insuranceRepository.save(
                InsuranceParams(
                    vehicleId = vehicleId,
                    typeName = "OSAGO",
                    endEpochDay = LocalDate.now().plusDays(200).toEpochDay(),
                ),
            )
        }
        setPlanContent()

        // The insurance section sits below the fold; wait for the list, then
        // scroll the policy row into view before tapping it.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Reminders").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("ОСАГО"))
        composeRule.onNodeWithText("ОСАГО").performClick()
        composeRule.onNodeWithText("Policy").assertIsDisplayed()

        composeRule.onNodeWithText("Delete").performClick()
        composeRule.onNodeWithText("Delete?").assertIsDisplayed()
        // Two "Delete" texts now: the editor's button behind the confirm
        // dialog; the confirm's own button comes last in the semantics tree.
        composeRule.onAllNodesWithText("Delete")[1].performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("No policies yet").fetchSemanticsNodes().isNotEmpty()
        }
        runTest {
            assertTrue(insuranceRepository.getAll().isEmpty())
        }
    }

    @Test
    fun presetEditor_deleteButton_deletesPreset_plansKeepTitle() {
        runTest {
            val vehicleId = seedVehicle()
            val presetId =
                servicePresetRepository.save(ServicePresetParams(name = "Гараж на Садовой"))
            plannedMaintenanceRepository.save(
                PlannedMaintenanceParams(
                    vehicleId = vehicleId,
                    presetId = presetId,
                    title = "ТО у дома",
                    dueEpochDay = LocalDate.now().plusDays(30).toEpochDay(),
                ),
            )
        }
        setPlanContent()

        // Open the plan form, select the preset, edit it.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("+ Plan").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("+ Plan").performClick()
        composeRule.onNodeWithText("Preset").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Гараж на Садовой").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Гараж на Садовой").performClick()
        composeRule.onNodeWithText("Edit preset").performClick()

        // The preset editor opens prefilled; deleting asks for confirmation.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.onNodeWithText("Delete?").assertIsDisplayed()
        // Two "Delete" texts now: the editor's button behind the confirm
        // dialog; the confirm's own button comes last in the semantics tree.
        composeRule.onAllNodesWithText("Delete")[1].performClick()

        // The plan form reopens; the preset is gone, the plan keeps its title.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("+ Plan").fetchSemanticsNodes().isNotEmpty()
        }
        runTest {
            assertTrue(servicePresetRepository.getAll().isEmpty())
            assertEquals("ТО у дома", plannedMaintenanceRepository.getAll().single().title)
        }
    }

    /** A text inside the open dialog — the screen behind it can carry the same label. */
    private fun dialogText(text: String): SemanticsNodeInteraction =
        composeRule.onNode(hasText(text) and hasAnyAncestor(isDialog()), useUnmergedTree = true)

    @Test
    fun cancelledSection_absentWithoutCancelledPlans() {
        runTest { seedVehicle() }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("+ Plan").fetchSemanticsNodes().isNotEmpty()
        }
        // No cancelled rows — no section at all, not even a zero-count header.
        assertTrue(
            composeRule.onAllNodesWithText("Cancelled plans", substring = true).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun cancelledSection_collapsedWithCount_expandsToMutedRow() {
        runTest {
            val vehicleId = seedVehicle()
            plannedMaintenanceRepository.save(
                PlannedMaintenanceParams(
                    vehicleId = vehicleId,
                    title = "Зимние шины",
                    dueEpochDay = LocalDate.of(2027, 4, 5).toEpochDay(),
                    dueKm = 150_000,
                    notes = "  Купить комплект  ",
                    status = PlannedMaintenanceStatus.CANCELLED,
                ),
            )
        }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("+ Plan").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Cancelled plans (1)"))
        // Collapsed by default: the header shows the count, the row stays hidden.
        composeRule.onNodeWithText("Cancelled plans (1)").assertIsDisplayed()
        composeRule.onNodeWithText("Зимние шины").assertDoesNotExist()

        composeRule.onNodeWithText("Cancelled plans (1)").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Зимние шины").fetchSemanticsNodes().isNotEmpty()
        }
        // Scroll to the row's LAST line, so the whole row is above the fold.
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Купить комплект"))
        composeRule.onNodeWithText("Зимние шины").assertIsDisplayed()
        // The muted row shows the due line and the trimmed notes.
        val dueLine =
            "due ${formatEpochDay(LocalDate.of(2027, 4, 5).toEpochDay())} · " +
                "due at ${formatNumber(150_000)} km"
        composeRule.onNodeWithText(dueLine).assertIsDisplayed()
        composeRule.onNodeWithText("Купить комплект").assertIsDisplayed()
    }

    @Test
    fun cancelledSection_deleteRoutesThroughConfirmDialog() {
        runTest {
            val vehicleId = seedVehicle()
            plannedMaintenanceRepository.save(
                PlannedMaintenanceParams(
                    vehicleId = vehicleId,
                    title = "Зимние шины",
                    status = PlannedMaintenanceStatus.CANCELLED,
                ),
            )
        }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("+ Plan").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Cancelled plans (1)"))
        composeRule.onNodeWithText("Cancelled plans (1)").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Зимние шины").fetchSemanticsNodes().isNotEmpty()
        }
        // The row starts below the fold — bring it on screen before tapping
        // its affordances (the click injects at the node's coordinates).
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Зимние шины"))
        // The cancelled row carries the same delete affordance as the open
        // cards; with no open plans its icon is the only one on screen. The
        // icon lands after the row title (same race as the deleteIcon guard
        // above), so wait for it before tapping.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithContentDescription("Delete plan").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Delete plan").performClick()
        composeRule.onNodeWithText("Delete?").assertIsDisplayed()
        composeRule.onNodeWithText("The plan will be permanently removed.").assertIsDisplayed()
        composeRule.onNodeWithText("Delete").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Зимние шины").fetchSemanticsNodes().isEmpty()
        }
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Cancelled plans", substring = true).fetchSemanticsNodes().isEmpty()
        }
        runTest {
            assertTrue(plannedMaintenanceRepository.getAll().isEmpty())
        }
    }

    @Test
    fun todoSection_showsRowsWithTitleAndCheckbox_only() {
        runTest { seedVehicleWithTodo(note = "Присмотреть к ноябрю") }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Купить масло").fetchSemanticsNodes().isNotEmpty()
        }
        // The row: title + checkbox, nothing else — the note never shows in
        // the list, only inside the form.
        composeRule.onNodeWithText("Купить масло").assertIsDisplayed()
        composeRule.onAllNodesWithText("Присмотреть к ноябрю").fetchSemanticsNodes().isEmpty()
        composeRule.onNode(isToggleable()).assertIsDisplayed().assertIsOff()
    }

    @Test
    fun todoRow_checkingTheCheckbox_archivesTheRow_behindTheCollapsedArchive() {
        runTest { seedVehicleWithTodo() }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Купить масло").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(isToggleable()).performClick()

        // Ticking completes the task: it leaves the active list, and the
        // archive section appears — collapsed, so the row stays hidden.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Купить масло").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Task archive"))
        composeRule.onNodeWithText("Task archive").assertIsDisplayed()
        composeRule.onNodeWithText("Купить масло").assertDoesNotExist()

        // Expanding shows the archived row again.
        composeRule.onNodeWithText("Task archive").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Купить масло").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Купить масло").assertIsDisplayed()
    }

    @Test
    fun todoRow_tappingTheTitle_opensTheFormPrefilled() {
        runTest { seedVehicleWithTodo(note = "Присмотреть к ноябрю") }
        setPlanContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Купить масло").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Купить масло").performClick()

        // The form doubles as the note view: both fields come prefilled.
        dialogText("Task").assertIsDisplayed()
        dialogText("Купить масло").assertIsDisplayed()
        dialogText("Присмотреть к ноябрю").assertIsDisplayed()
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
                            todoItemRepository = todoItemRepository,
                            servicePresetRepository = servicePresetRepository,
                            attachmentRepository = attachmentRepository,
                            attachmentSaver = fakeAttachmentSaver,
                        ),
                )
            }
        }
    }

    private suspend fun seedVehicle(): Long {
        val vehicleId =
            vehicleRepository.save(
                VehicleParams(
                    name = "Daily",
                    make = "Toyota",
                    model = "Corolla",
                    createdAtEpochDay = 20_000,
                ),
            )
        return vehicleId
    }

    private suspend fun seedVehicleWithTodo(
        title: String = "Купить масло",
        note: String? = null,
    ) {
        val vehicleId = seedVehicle()
        todoItemRepository.save(
            TodoItemParams(
                vehicleId = vehicleId,
                title = title,
                note = note,
                createdAtEpochDay = LocalDate.now().toEpochDay(),
            ),
        )
    }

    private suspend fun seedVehicleWithWornPartAndExpiringInsurance() {
        val vehicleId = seedVehicle()
        odometerRepository.add(
            OdometerEntryParams(
                vehicleId = vehicleId,
                epochDay = LocalDate.now().toEpochDay(),
                km = 109_000,
            ),
        )
        partRepository.save(
            PartParams(
                vehicleId = vehicleId,
                name = "Engine oil",
                installedEpochDay = LocalDate.now().toEpochDay() - 300,
                installedKm = 100_000,
                intervalKm = 10_000,
                status = PartStatus.ACTIVE,
            ),
        )
        insuranceRepository.save(
            InsuranceParams(
                vehicleId = vehicleId,
                typeName = "OSAGO",
                insurer = "Ingosstrakh",
                endEpochDay = LocalDate.now().toEpochDay() + 10,
            ),
        )
    }

    private companion object {
        const val TIMEOUT_MILLIS = 30_000L
        const val VEHICLE_ID = 1L
    }
}
