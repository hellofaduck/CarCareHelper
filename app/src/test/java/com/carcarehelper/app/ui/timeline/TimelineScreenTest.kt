package com.carcarehelper.app.ui.timeline

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertAny
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationItemKind
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationItemParams
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeTimelineSettingsStore
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
 * Compose UI tests for the Timeline FAB, the add/edit operation form, the
 * day-grouped list and the vehicle/odometer hero (in-memory Room
 * repositories, same pattern as AppShellTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimelineScreenTest {
    private val composeRule = createComposeRule()

    /**
     * The database closes only AFTER the compose rule fully finished — the
     * outer RuleChain position guarantees that. Closing in @After races the
     * UI instead: @After runs BEFORE the rule teardown, so the scenario, the
     * ViewModel scope and the uiState collectors are still alive while the
     * in-memory database goes away, and a save/delete chain or an
     * invalidation re-query that STARTS after close() completed throws
     * Room's IllegalStateException("Database is closed") — issue #25's
     * teardown flake. See [CloseRoomAfterComposeRule].
     */
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(CloseRoomAfterComposeRule { if (::database.isInitialized) database else null })
            .around(composeRule)

    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var odometerRepository: OdometerRepository
    private lateinit var operationRepository: OperationRepository

    private var seededVehicleId: Long = 0L
    private var seededOperationId: Long = 0L

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    CarCareDatabase::class.java,
                ).allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
        odometerRepository = OdometerRepository(database.odometerDao())
        operationRepository = OperationRepository(database.operationDao())
    }

    @Test
    fun fab_appearsWithVehicle_andOpensForm() {
        runTest { seedVehicle() }
        setTimelineContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule
                .onAllNodesWithText("No records yet")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Add record").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Add record").performClick()
        composeRule.onNodeWithText("New record").assertIsDisplayed()
    }

    @Test
    fun operationForm_titleRequired_blocksSave() {
        runTest { seedVehicle() }
        setTimelineContent()
        openFormViaFab()

        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNodeWithText("Enter a title").assertIsDisplayed()
        // The form is still open.
        composeRule.onNodeWithText("New record").assertIsDisplayed()
    }

    @Test
    fun operationForm_odometerBelowLast_showsWarning_andAllowsSave() {
        runTest { seedVehicleWithOdometer() }
        setTimelineContent()
        openFormViaFab()

        // Default is the current reading; go below it to trigger the warning.
        composeRule.onNodeWithText("Odometer, km (optional)").performTextClearance()
        composeRule.onNodeWithText("Odometer, km (optional)").performTextInput("90000")
        // The form grew a «ТО» row under the category, so the warning line can
        // sit below the fold — scroll it into view before asserting.
        composeRule.onNodeWithText("Below the last reading", substring = true).performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("Title").performTextInput("Wash")
        composeRule.onNodeWithText("Save").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Wash").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("New record").assertDoesNotExist()

        // The card proves the OPERATION write landed; the odometer entry is a
        // SECOND write of the same save and can still be in flight — wait for
        // it instead of asserting whatever a racing read happens to see.
        composeRule.waitUntil(WRITE_TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking {
                odometerRepository.observeAllForVehicle(seededVehicleId).first()
            }.map { it.km }.toSet() == setOf(100_000, 90_000)
        }
        runTest {
            val operations = operationRepository.observeAllForVehicle(seededVehicleId).first()
            assertEquals(1, operations.size)
            assertEquals("Wash", operations.single().title)
            assertEquals(90_000, operations.single().odometerKm)
            // The below-last km is still recorded as an odometer entry.
            val entries = odometerRepository.observeAllForVehicle(seededVehicleId).first()
            assertEquals(setOf(100_000, 90_000), entries.map { it.km }.toSet())
        }
    }

    @Test
    fun operationEdit_odometerBelowLast_showsNoWarning() {
        runTest {
            seedVehicleWithOdometer()
            // A legitimate historical record below the latest reading (100_000).
            operationRepository.save(
                OperationParams(
                    vehicleId = seededVehicleId,
                    epochDay = LocalDate.now().minusDays(30).toEpochDay(),
                    odometerKm = 60_000,
                    category = OperationCategory.MAINTENANCE,
                    title = "Oil change",
                ),
            )
        }
        setTimelineContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil change").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Oil change").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Edit record").fetchSemanticsNodes().isNotEmpty()
        }
        // The prefilled 60 000 sits below the latest reading, but this is an
        // EDIT of an older record — the below-last warning is a NEW-entry
        // typo guard and must stay quiet.
        composeRule.onNodeWithText("Below the last reading", substring = true).assertDoesNotExist()

        // Retyping an even lower mileage in the edit form must not summon it.
        composeRule.onNodeWithText("Odometer, km (optional)").performTextClearance()
        composeRule.onNodeWithText("Odometer, km (optional)").performTextInput("30000")
        composeRule.onNodeWithText("Below the last reading", substring = true).assertDoesNotExist()
    }

    @Test
    fun operationRow_click_opensEditFormPrefilled() {
        runTest {
            seedVehicleWithOdometer()
            operationRepository.save(
                OperationParams(
                    vehicleId = seededVehicleId,
                    epochDay = LocalDate.now().minusDays(3).toEpochDay(),
                    odometerKm = 100_000,
                    category = OperationCategory.MAINTENANCE,
                    title = "Oil change",
                ),
            )
        }
        setTimelineContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil change").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Oil change").performClick()
        composeRule.onNodeWithText("Edit record").assertIsDisplayed()
        // The form is prefilled: one "Oil change" node is an editable field.
        composeRule.onAllNodesWithText("Oil change").assertAny(hasSetTextAction())
    }

    @Test
    fun operationForm_deleteAction_hiddenInNewMode() {
        runTest { seedVehicle() }
        setTimelineContent()
        openFormViaFab()

        // Destructive action only exists when an existing record is edited.
        composeRule.onNodeWithContentDescription("Delete record").assertDoesNotExist()
    }

    @Test
    fun operationEdit_confirmDelete_deletesRecordAndClosesForm() {
        runTest {
            seedVehicleWithOdometer()
            operationRepository.save(
                OperationParams(
                    vehicleId = seededVehicleId,
                    epochDay = LocalDate.now().minusDays(3).toEpochDay(),
                    category = OperationCategory.MAINTENANCE,
                    title = "Oil change",
                ),
            )
        }
        setTimelineContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil change").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Oil change").performClick()
        composeRule.onNodeWithContentDescription("Delete record").performClick()

        // Confirmation dialog: error-colored Delete confirm removes the row.
        composeRule.onNodeWithText("Delete?").assertIsDisplayed()
        composeRule.onNodeWithText("Delete").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil change").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("Edit record").assertDoesNotExist()
        runTest {
            assertEquals(0, operationRepository.observeAllForVehicle(seededVehicleId).first().size)
        }
    }

    @Test
    fun dayGroup_sameDayOperations_renderSingleDateHeader() {
        val day = LocalDate.now().minusDays(3)
        runTest {
            seedVehicleWithOdometer()
            operationRepository.save(
                OperationParams(
                    vehicleId = seededVehicleId,
                    epochDay = day.toEpochDay(),
                    odometerKm = 100_000,
                    category = OperationCategory.MAINTENANCE,
                    title = "Oil change",
                    totalCost = 4_500,
                ),
            )
            operationRepository.save(
                OperationParams(
                    vehicleId = seededVehicleId,
                    epochDay = day.toEpochDay(),
                    odometerKm = null,
                    category = OperationCategory.OTHER,
                    title = "Wash",
                    totalCost = 2_000,
                ),
            )
        }
        setTimelineContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil change").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Wash").assertIsDisplayed()

        // Both records collapsed into one day block: the localized date and
        // the day total appear exactly once, in the block header.
        val dateText = formatEpochDay(day.toEpochDay())
        assertEquals(1, composeRule.onAllNodesWithText(dateText).fetchSemanticsNodes().size)
        val dayTotalText =
            applicationContext.getString(R.string.cost_amount_fmt, formatNumber(6_500), CURRENCY_RUB_SYMBOL)
        assertEquals(1, composeRule.onAllNodesWithText(dayTotalText).fetchSemanticsNodes().size)
    }

    @Test
    fun odometerChangeRows_followTheShowSetting_operationsStay() {
        val day = LocalDate.now().minusDays(3).toEpochDay()
        runTest {
            seedVehicle()
            // An operation with its own reading (never duplicated into a row)
            // and one standalone reading a day later (its own quiet row).
            operationRepository.save(
                OperationParams(
                    vehicleId = seededVehicleId,
                    epochDay = day,
                    odometerKm = 100_000,
                    category = OperationCategory.MAINTENANCE,
                    title = "Oil change",
                ),
            )
            odometerRepository.add(
                OdometerEntryParams(vehicleId = seededVehicleId, epochDay = day, km = 100_000),
            )
            odometerRepository.add(
                OdometerEntryParams(vehicleId = seededVehicleId, epochDay = day + 2, km = 102_000),
            )
        }
        val settingsStore = FakeTimelineSettingsStore()
        setTimelineContent(settingsStore)

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil change").fetchSemanticsNodes().isNotEmpty()
        }
        // On by default: one odometer-update row for the standalone reading.
        assertEquals(1, composeRule.onAllNodesWithText("Odometer update").fetchSemanticsNodes().size)

        settingsStore.setShowOdometerChanges(false)
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Odometer update").fetchSemanticsNodes().isEmpty()
        }
        // The operation row stays whatever the setting says.
        composeRule.onNodeWithText("Oil change").assertIsDisplayed()
    }

    @Test
    fun hero_showsVehicleAndOdometer_dialogUpdatesMileage() {
        runTest { seedVehicleWithOdometer() }
        setTimelineContent()

        val km100 = applicationContext.getString(R.string.unit_km, formatNumber(100_000))
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(km100).fetchSemanticsNodes().isNotEmpty()
        }
        // The hero names the section, not the car — the switcher above it
        // already says whose mileage this is.
        composeRule.onNodeWithText("Mileage").assertIsDisplayed()
        composeRule.onNodeWithText("Daily").assertDoesNotExist()
        // The reading sits in the hero and — with no operations yet — also in
        // its own feed row, so any matching node proves the hero shows it.
        assertTrue(composeRule.onAllNodesWithText(km100).fetchSemanticsNodes().isNotEmpty())

        openUpdateOdometerDialog()
        composeRule.onNodeWithText("Odometer, km").performTextClearance()
        composeRule.onNodeWithText("Odometer, km").performTextInput("110000")
        composeRule.onNodeWithText("Save").performClick()

        val km110 = applicationContext.getString(R.string.unit_km, formatNumber(110_000))
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(km110).fetchSemanticsNodes().isNotEmpty()
        }
        runTest {
            assertEquals(110_000, odometerRepository.latestForVehicle(seededVehicleId)?.km)
        }
    }

    @Test
    fun heroDialog_smallerKm_showsWarning_butStillSaves() {
        runTest { seedVehicleWithOdometer() }
        setTimelineContent()
        openUpdateOdometerDialog()

        composeRule.onNodeWithText("Odometer, km").performTextClearance()
        composeRule.onNodeWithText("Odometer, km").performTextInput("90000")
        composeRule.onNodeWithText("Below the last reading", substring = true).assertIsDisplayed()

        // The warning is non-blocking: save records the reading anyway.
        composeRule.onNodeWithText("Save").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule
                .onAllNodesWithText("Update mileage")
                .fetchSemanticsNodes()
                .isEmpty()
        }

        // A later higher reading flips the hero once its insert settles, which
        // (single main queue, FIFO) also proves the earlier below-last insert
        // was processed.
        openUpdateOdometerDialog()
        composeRule.onNodeWithText("Odometer, km").performTextClearance()
        composeRule.onNodeWithText("Odometer, km").performTextInput("110000")
        composeRule.onNodeWithText("Save").performClick()
        val km110 = applicationContext.getString(R.string.unit_km, formatNumber(110_000))
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(km110).fetchSemanticsNodes().isNotEmpty()
        }

        runTest {
            val entries = odometerRepository.observeAllForVehicle(seededVehicleId).first()
            assertEquals(setOf(100_000, 90_000, 110_000), entries.map { entry -> entry.km }.toSet())
        }
    }

    @Test
    fun heroDialog_equalKm_skipsDuplicateInsert() {
        runTest { seedVehicleWithOdometer() }
        setTimelineContent()

        // Save the prefilled value unchanged: equal to the latest reading.
        openUpdateOdometerDialog()
        composeRule.onNodeWithText("Save").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule
                .onAllNodesWithText("Update mileage")
                .fetchSemanticsNodes()
                .isEmpty()
        }

        // Save a different value afterwards; once it shows up in the UI the
        // earlier equal-km save has settled too — and must have added nothing.
        openUpdateOdometerDialog()
        composeRule.onNodeWithText("Odometer, km").performTextClearance()
        composeRule.onNodeWithText("Odometer, km").performTextInput("110000")
        composeRule.onNodeWithText("Save").performClick()
        val km110 = applicationContext.getString(R.string.unit_km, formatNumber(110_000))
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(km110).fetchSemanticsNodes().isNotEmpty()
        }

        runTest {
            val entries = odometerRepository.observeAllForVehicle(seededVehicleId).first()
            assertEquals(listOf(100_000, 110_000), entries.map { entry -> entry.km }.sorted())
        }
    }

    @Test
    fun operationForm_tableMode_convertsAggregatesToRows_sumsAndSavesItems() {
        runTest { seedVehicle() }
        setTimelineContent()
        openFormViaFab()

        composeRule.onNodeWithText("Parts cost, ₽ (optional)").performTextInput("1000")
        composeRule.onNodeWithText("Labor cost, ₽ (optional)").performTextInput("2000")

        composeRule.onNodeWithText("Works and parts table").performClick()

        // The aggregate fields are replaced by the two sections; the typed
        // numbers survived as one WORK and one PART row with empty names, each
        // section summing its own entity. The table sits low in the scrollable
        // form, so drive visibility via scrollTo.
        composeRule.onNodeWithText("Remove table").assertExists()
        composeRule.onNodeWithText("Parts cost, ₽ (optional)").assertDoesNotExist()
        composeRule.onNodeWithText("Works").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(sectionSumOf(2_000)).assertExists()
        composeRule.onNodeWithText(sectionSumOf(1_000)).assertExists()

        composeRule.onNodeWithText("Title").performTextInput("Service")
        composeRule.onNodeWithText("Save").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("New record").fetchSemanticsNodes().isEmpty()
        }

        val operationId =
            runBlocking {
                operationRepository
                    .observeAllForVehicle(seededVehicleId)
                    .first()
                    .single()
                    .id
            }
        composeRule.waitUntil(WRITE_TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { operationRepository.getItemsForOperation(operationId).isNotEmpty() }
        }
        runTest {
            val items = operationRepository.getItemsForOperation(operationId)
            assertEquals(listOf(OperationItemKind.WORK, OperationItemKind.PART), items.map { item -> item.kind })
            assertEquals(listOf(2_000L, 1_000L), items.map { item -> item.cost })
            // The sums became the aggregate costs of the saved operation.
            val operation = operationRepository.observeAllForVehicle(seededVehicleId).first().single()
            assertEquals(1_000L, operation.partsCost)
            assertEquals(2_000L, operation.laborCost)
            assertEquals(3_000L, operation.totalCost)
        }
    }

    @Test
    fun operationForm_worksAndPartsLiveSideBySide_withSeparateSums() {
        runTest { seedVehicle() }
        setTimelineContent()
        openFormViaFab()

        composeRule.onNodeWithText("Labor cost, ₽ (optional)").performTextInput("2000")
        composeRule.onNodeWithText("Works and parts table").performClick()

        // One WORK row seeded from the labor field: the works section sums it
        // while the parts section sits beside it, still without a cost.
        composeRule.onNodeWithText("Works").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Parts").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(sectionSumOf(2_000)).assertExists()

        // A part row added below counts in parallel, not into the works sum.
        composeRule.onNodeWithText("Add part").performScrollTo().performClick()
        composeRule.onAllNodesWithText("Cost, ₽")[1].performTextInput("500")

        composeRule.onNodeWithText(sectionSumOf(500)).assertExists()
        composeRule.onNodeWithText(sectionSumOf(2_000)).assertExists()
    }

    @Test
    fun operationForm_removeTable_returnsSumsAsManualFields() {
        runTest { seedVehicle() }
        setTimelineContent()
        openFormViaFab()

        composeRule.onNodeWithText("Parts cost, ₽ (optional)").performTextInput("1000")
        composeRule.onNodeWithText("Labor cost, ₽ (optional)").performTextInput("2000")
        composeRule.onNodeWithText("Works and parts table").performClick()

        // Destructive switch-back asks first: the confirm dialog appears over
        // the unchanged table (the "Add work" affordance is still there).
        composeRule.onNodeWithText("Remove table").performClick()
        composeRule.onNodeWithText("Remove table?").assertIsDisplayed()
        composeRule.onNodeWithText("Add work").assertExists()

        // Confirm: rows drop, their sums become the manual aggregate fields.
        composeRule.onNodeWithText("Remove").performClick()
        composeRule.onNodeWithText("Works and parts table").assertExists()
        composeRule.onNodeWithText("Add work").assertDoesNotExist()
        composeRule.onAllNodesWithText("1000").assertAny(hasSetTextAction())
        composeRule.onAllNodesWithText("2000").assertAny(hasSetTextAction())
    }

    @Test
    fun operationEdit_withItems_opensSimple_andSavingKeepsTheStoredRows() {
        seedOperationWithItems()
        setTimelineContent()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Big service").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Big service").performClick()

        // Even a record that HAS rows opens with common fields only: the
        // aggregate costs carry the stored sums, the table stays behind its
        // button, nothing about the rows is on screen.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Edit record").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Works and parts table").performScrollTo().assertExists()
        composeRule.onNodeWithText("Add work").assertDoesNotExist()
        composeRule.onAllNodesWithText("6000").assertAny(hasSetTextAction())
        composeRule.onAllNodesWithText("4000").assertAny(hasSetTextAction())

        // Saving the untouched form must not drop the hidden rows.
        composeRule.onNodeWithText("Save").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Edit record").fetchSemanticsNodes().isEmpty()
        }
        // Dialog dismissal is NOT a write barrier: saveOperation runs
        // fire-and-forget (TimelineViewModel.saveOperation), and the rows are
        // byte-identical before and after the save, so the items read below
        // cannot tell the two apart. Wait for the one observable marker the
        // save writes — the derived total replacing the seeded null — before
        // asserting on the rows (WRITE_TIMEOUT_MILLIS, same rationale as the
        // odometer-entry waits).
        composeRule.waitUntil(WRITE_TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking {
                operationRepository
                    .observeAllForVehicle(seededVehicleId)
                    .first()
                    .single()
                    .totalCost == 10_000L
            }
        }
        runTest {
            val items = operationRepository.getItemsForOperation(seededOperationId)
            assertEquals(listOf(OperationItemKind.WORK, OperationItemKind.PART), items.map { item -> item.kind })
        }
    }

    @Test
    fun operationEdit_revealedTable_showsStoredRows_andRemovingThemDropsOnSave() {
        seedOperationWithItems()
        setTimelineContent()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Big service").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Big service").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Edit record").fetchSemanticsNodes().isNotEmpty()
        }

        // The button reveals the stored rows — not a fresh table seeded from
        // the aggregate fields — with each section summing its own entity.
        composeRule.onNodeWithText("Works and parts table").performScrollTo().performClick()
        composeRule.onNodeWithText("Замена масла").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(sectionSumOf(4_000)).assertExists()
        composeRule.onNodeWithText(sectionSumOf(6_000)).assertExists()

        // Removing the table and saving must also drop the stored rows.
        composeRule.onNodeWithText("Remove table").performScrollTo().performClick()
        composeRule.onNodeWithText("Remove table?").assertIsDisplayed()
        composeRule.onNodeWithText("Remove").performClick()
        composeRule.onNodeWithText("Works and parts table").assertExists()
        composeRule.onNodeWithText("Add work").assertDoesNotExist()
        composeRule.onNodeWithText("Save").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Edit record").fetchSemanticsNodes().isEmpty()
        }
        composeRule.waitUntil(WRITE_TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { operationRepository.getItemsForOperation(seededOperationId).isEmpty() }
        }
    }

    /** One saved record with a WORK and a PART row, as the import would leave it. */
    private fun seedOperationWithItems() {
        runTest {
            seedVehicleWithOdometer()
            val operationId =
                operationRepository.save(
                    OperationParams(
                        vehicleId = seededVehicleId,
                        epochDay = LocalDate.now().minusDays(1).toEpochDay(),
                        category = OperationCategory.MAINTENANCE,
                        title = "Big service",
                        partsCost = 6_000,
                        laborCost = 4_000,
                    ),
                )
            operationRepository.saveItems(
                operationId,
                listOf(
                    OperationItemParams(
                        operationId = operationId,
                        kind = OperationItemKind.WORK,
                        name = "Замена масла",
                        cost = 4_000,
                        sortOrder = 0,
                    ),
                    OperationItemParams(
                        operationId = operationId,
                        kind = OperationItemKind.PART,
                        name = "Масло 5W-30 (5 л)",
                        cost = 6_000,
                        sortOrder = 1,
                    ),
                ),
            )
            seededOperationId = operationId
        }
    }

    @Test
    fun dayBlocks_acrossYears_renderYearSeparatorsAtBoundaries() {
        // Three years, newest first: each year's first block carries a year
        // separator, exactly one per year. The list composes only the visible
        // window, so every boundary is checked at its own scroll position.
        runTest {
            seedVehicle()
            seedOperation(LocalDate.of(2025, 6, 10), "Spark plugs")
            seedOperation(LocalDate.of(2024, 3, 2), "Brake fluid")
            seedOperation(LocalDate.of(2023, 11, 30), "Cabin filter")
        }
        setTimelineContent()

        // Top of the feed: the newest year opens the list, its header alone.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("2025").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Spark plugs").assertIsDisplayed()
        composeRule.onNodeWithText("2025").assertIsDisplayed()
        assertEquals(1, composeRule.onAllNodesWithText("2025").fetchSemanticsNodes().size)

        // The 2024 boundary sits directly above the 2024 block.
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Brake fluid"))
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("2024").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("2024").assertIsDisplayed()
        assertEquals(1, composeRule.onAllNodesWithText("2024").fetchSemanticsNodes().size)

        // The 2023 boundary, one scroll further down.
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Cabin filter"))
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("2023").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("2023").assertIsDisplayed()
        assertEquals(1, composeRule.onAllNodesWithText("2023").fetchSemanticsNodes().size)
    }

    private suspend fun seedOperation(
        day: LocalDate,
        title: String,
    ) {
        operationRepository.save(
            OperationParams(
                vehicleId = seededVehicleId,
                epochDay = day.toEpochDay(),
                category = OperationCategory.OTHER,
                title = title,
            ),
        )
    }

    private val applicationContext: Context
        get() = RuntimeEnvironment.getApplication()

    /** A section's running sum as the table renders it (the shipped ₽ symbol). */
    private fun sectionSumOf(cost: Long): String =
        applicationContext.getString(R.string.cost_amount_fmt, formatNumber(cost), CURRENCY_RUB_SYMBOL)

    private fun openUpdateOdometerDialog() {
        // The hero is titled «Пробег»/«Mileage» — the car's own name lives in
        // the switcher above it.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Mileage").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Mileage").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Update mileage").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openFormViaFab() {
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule
                .onAllNodesWithContentDescription("Add record")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Add record").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("New record").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun setTimelineContent(timelineSettingsStore: FakeTimelineSettingsStore = FakeTimelineSettingsStore()) {
        composeRule.setContent {
            CarCareHelperTheme {
                TimelineScreen(
                    dependencies =
                        TimelineDependencies(
                            vehicleRepository = vehicleRepository,
                            odometerRepository = odometerRepository,
                            operationRepository = operationRepository,
                            oilRepository = OilRepository(database.oilCheckDao, database.oilReminderDao),
                            servicePresetRepository = ServicePresetRepository(database.servicePresetDao()),
                            selectionStore = FakeVehicleSelectionStore(),
                        ),
                    timelineSettingsStore = timelineSettingsStore,
                )
            }
        }
    }

    private suspend fun seedVehicle() {
        seededVehicleId =
            vehicleRepository.save(
                VehicleParams(
                    name = "Daily",
                    make = "Toyota",
                    model = "Corolla",
                    createdAtEpochDay = 20_000,
                ),
            )
    }

    private suspend fun seedVehicleWithOdometer() {
        seedVehicle()
        odometerRepository.add(
            OdometerEntryParams(
                vehicleId = seededVehicleId,
                epochDay = LocalDate.now().minusDays(10).toEpochDay(),
                km = 100_000,
            ),
        )
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L

        /**
         * Budget for waiting until a repository WRITE is observable in the
         * database. The dialog closing only means the UI round-trip is done;
         * under the load of a full-suite run the write can still be in
         * flight, and 10s proved too tight for it exactly here.
         */
        const val WRITE_TIMEOUT_MILLIS = 30_000L

        /** The shipped currency symbol — the tests render the default. */
        const val CURRENCY_RUB_SYMBOL = "₽"
    }
}
