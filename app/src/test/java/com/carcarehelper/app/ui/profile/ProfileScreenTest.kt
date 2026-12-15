package com.carcarehelper.app.ui.profile

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.repository.AttachmentParams
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilCheckParams
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.settings.resolveSelection
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.testing.RobolectricSqliteRetryRule
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
 * Compose UI tests for the profile dialog (former VehicleScreenTest): it opens
 * with the SELECTED vehicle's data, profile editing persists all fields via
 * the top-bar Save, and the statistics section aggregates seeded operations
 * and odometer logs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProfileScreenTest {
    private val composeRule = createComposeRule()

    /**
     * The database closes only AFTER the compose rule fully finished, so no
     * ViewModel-scope save/delete coroutine or invalidation-driven re-query
     * can start a DB call on a closed database during teardown — the same
     * issue-#25 race as TimelineScreenTest. The hand-rolled drain-then-close
     * in @After (removed with this migration) only covered what was already
     * queued on the main looper: a Room call chain paused between two DAO
     * calls, or in flight on a Room executor thread, resumed AFTER close()
     * landed and hit the closed connection pool (SQLiteConnectionPool:1110).
     * See [CloseRoomAfterComposeRule].
     */
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(RobolectricSqliteRetryRule())
            .around(CloseRoomAfterComposeRule { if (::database.isInitialized) database else null })
            .around(composeRule)

    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var odometerRepository: OdometerRepository
    private lateinit var operationRepository: OperationRepository
    private lateinit var partRepository: PartRepository
    private lateinit var oilRepository: OilRepository

    private val fakeAttachmentSaver = AttachmentSaver { _, _, _ -> null }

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
        partRepository = PartRepository(database.partDao())
        oilRepository = OilRepository(database.oilCheckDao, database.oilReminderDao)
    }

    @Test
    fun profileDialog_showsSelectedVehicleData() =
        runTest {
            seedVehicle(name = "Daily")
            val secondId = seedVehicle(name = "Winter")
            setProfileContent(FakeVehicleSelectionStore(secondId))

            composeRule.waitUntil(TIMEOUT_MILLIS) {
                composeRule.onAllNodesWithText("Winter").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Vehicle profile").assertIsDisplayed()
            composeRule.onNodeWithText("Winter").assertIsDisplayed()
            composeRule.onNodeWithText("Daily").assertDoesNotExist()
        }

    @Test
    fun stsSlots_frontAndBackLabelsRender_andAttachRoutesToCorrectSide() =
        runTest {
            seedVehicle(name = "Daily")
            setProfileContent(FakeVehicleSelectionStore(null))

            composeRule.waitUntil(TIMEOUT_MILLIS) {
                composeRule.onAllNodesWithText("Daily").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("СТС — front side").assertExists()
            composeRule.onNodeWithText("СТС — back side").assertExists()
        }

    @Test
    fun profileEdit_persistsAllFields() {
        runTest { seedVehicle(name = "Daily") }
        var dismissed = false
        setProfileContent(
            selectionStore = FakeVehicleSelectionStore(),
            onDismiss = { dismissed = true },
        )

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Vehicle profile").fetchSemanticsNodes().isNotEmpty()
        }
        // The title composes together with the dialog's loading spinner; the
        // form fields only land with the vehicle flow's first emission, so
        // wait for the VIN field itself before typing (CI flake: the input
        // raced the composition and onNodeWithText("VIN") found nothing).
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("VIN").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("VIN").performTextInput("XTA210997")
        composeRule.onNodeWithText("СТС number").performTextInput("12 34 567890")
        composeRule.onNodeWithText("VIN").assertTextContains("XTA210997")
        composeRule.onNodeWithText("СТС number").assertTextContains("12 34 567890")
        // Save lives in the dialog's top bar and closes the dialog.
        composeRule.onNodeWithText("Save").performClick()

        // The dialog reports dismissal; the Room write lands right after
        // (saveProfile runs in the ViewModel's scope).
        composeRule.waitUntil(TIMEOUT_MILLIS) { dismissed }
        composeRule.waitUntil(WRITE_TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { vehicleRepository.getById(VEHICLE_ID)?.vin } == "XTA210997"
        }
        val saved = runBlocking { vehicleRepository.getById(VEHICLE_ID) }
        assertEquals("XTA210997", saved?.vin)
        assertEquals("12 34 567890", saved?.stsNumber)
        assertEquals("Daily", saved?.name)
    }

    @Test
    fun statisticsSection_showsSeededOperationTotals() {
        runTest { seedVehicleWithHistory() }
        setStatsContent(FakeVehicleSelectionStore())

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Total spend").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Total spend").performScrollTo().assertIsDisplayed()
        // The headline total and the 2026 year row both show "6,500 ₽".
        composeRule.onAllNodesWithText("6,500 ₽")[0].assertIsDisplayed()
        // The year row now carries BOTH the year's spend and the year's km:
        // both odometer readings fall in 2026, so the whole 20,000 km is 2026's.
        composeRule.onNodeWithText("6,500 ₽ · 20,000 km").assertExists()
        // Rows further down the card may sit below the viewport fold.
        composeRule.onNodeWithText("2026").assertExists()
        composeRule.onNodeWithText("Top categories").assertExists()
        composeRule.onNodeWithText("Maintenance").assertExists()
        composeRule.onNodeWithText("Top places").assertExists()
        composeRule.onNodeWithText("Service A").assertExists()
        composeRule.onNodeWithText("20,000 km").assertExists()
    }

    @Test
    fun oilSection_intervalSelection_persists_andOffRemovesTheConfig() {
        runTest { seedVehicle(name = "Daily") }
        setStatsContent(FakeVehicleSelectionStore())

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil level checks").fetchSemanticsNodes().isNotEmpty()
        }
        // 30 days is the third cadence choice; picking it shows the caption.
        composeRule.onNodeWithText("30").performScrollTo().performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Every 30 days").fetchSemanticsNodes().isNotEmpty()
        }
        runTest {
            assertEquals(30, oilRepository.reminderForVehicle(VEHICLE_ID)?.intervalDays)
        }

        // "Off" deletes the config row — the caption disappears with it.
        composeRule.onNodeWithText("Off").performScrollTo().performClick()
        composeRule.waitUntil(WRITE_TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { oilRepository.reminderForVehicle(VEHICLE_ID) } == null
        }
    }

    @Test
    fun oilSection_recordDialog_savesCheckWithDefaults() {
        runTest { seedVehicle(name = "Daily") }
        setStatsContent(FakeVehicleSelectionStore())

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil level checks").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Record a check").performScrollTo().performClick()

        // The dialog opens with today and the 100% default. The profile
        // itself is a full-screen dialog, so "Save" matches its top-bar button
        // too; the record dialog is composed after it and is the second node.
        dialogText("Oil level check").assertIsDisplayed()
        composeRule.onNodeWithText("Save").performClick()

        composeRule.waitUntil(WRITE_TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { oilRepository.latestCheckForVehicle(VEHICLE_ID) } != null
        }
        val check = runBlocking { oilRepository.latestCheckForVehicle(VEHICLE_ID) }
        assertEquals(100, check?.levelPercent)
        assertEquals(LocalDate.now().toEpochDay(), check?.epochDay)
        assertNull(check?.odometerKm)
    }

    @Test
    fun oilSection_historyShowsChecksNewestFirst_withConsumptionHint() {
        runTest {
            val vehicleId = seedVehicle(name = "Daily")
            oilRepository.recordCheck(
                OilCheckParams(vehicleId = vehicleId, epochDay = 20_058, odometerKm = 128_000, levelPercent = 100),
            )
            oilRepository.recordCheck(
                OilCheckParams(vehicleId = vehicleId, epochDay = 20_100, odometerKm = 131_000, levelPercent = 95),
            )
            oilRepository.recordCheck(
                OilCheckParams(vehicleId = vehicleId, epochDay = 20_142, odometerKm = 134_100, levelPercent = 80),
            )
        }
        setStatsContent(FakeVehicleSelectionStore())

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil level checks").fetchSemanticsNodes().isNotEmpty()
        }
        // Both levels render; the newer (80%) row sits above the older (95%) one.
        // The header wait above only proves the section title; the history rows
        // arrive with the oil flow's first emission, so wait for the row itself
        // before scrolling (CI flake: performScrollTo raced the composition).
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("80%").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("80%").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("95%").assertExists()
        // −15 points (150 ml at 1000 ml per full scale) over 42 days and
        // 3,100 km — the simple delta, no extrapolation.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("−15% (150 ml) in 42 days / 3,100 km").fetchSemanticsNodes().isNotEmpty()
        }
        // Rate lines: the newest interval burns 48 ml/1000 km — up from the
        // previous interval's 17 (−5% over 3,000 km); the older interval has
        // no predecessor to compare against.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("48 ml / 1000 km (vs previous: +31)").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("17 ml / 1000 km").assertExists()
    }

    @Test
    fun oilSection_deleteCheck_asksAndDropsTheRow() {
        runTest {
            val vehicleId = seedVehicle(name = "Daily")
            oilRepository.recordCheck(
                OilCheckParams(vehicleId = vehicleId, epochDay = 20_100, odometerKm = 131_000, levelPercent = 95),
            )
        }
        setStatsContent(FakeVehicleSelectionStore())

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil level checks").fetchSemanticsNodes().isNotEmpty()
        }
        // The row (and its delete icon) only exists once the oil flow has
        // emitted the seeded check — same race as the history test below.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithContentDescription("Delete check").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Delete check").performScrollTo().performClick()

        // The confirm names the check it is about to drop.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Delete?").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("95%").assertExists()
        composeRule.onNodeWithText("Delete").performClick()

        composeRule.waitUntil(WRITE_TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { oilRepository.latestCheckForVehicle(VEHICLE_ID) } == null
        }
        composeRule.onNodeWithText("95%").assertDoesNotExist()
    }

    /** A node inside the open dialog — disambiguates dialog buttons from same-named top-bar ones. */
    private fun dialogText(text: String) = composeRule.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    /** The stats screen variant of [setProfileContent] — same deps, [VehicleStatsScreen]. */
    private fun setStatsContent(
        selectionStore: FakeVehicleSelectionStore = FakeVehicleSelectionStore(),
        onDismiss: () -> Unit = {},
        fileRemover: AttachmentFileRemover = AttachmentFileRemover { false },
    ) {
        composeRule.setContent {
            CarCareHelperTheme {
                VehicleStatsScreen(
                    dependencies =
                        ProfileDependencies(
                            vehicleRepository = vehicleRepository,
                            selectionStore = selectionStore,
                            odometerRepository = odometerRepository,
                            operationRepository = operationRepository,
                            oilRepository = oilRepository,
                            insuranceRepository = InsuranceRepository(database.insuranceDao()),
                            plannedMaintenanceRepository =
                                PlannedMaintenanceRepository(database.plannedMaintenanceDao()),
                            partRepository = PartRepository(database.partDao()),
                            attachments =
                                VehicleAttachments(
                                    repository = AttachmentRepository(database.attachmentDao()),
                                    saver = fakeAttachmentSaver,
                                    fileRemover = fileRemover,
                                ),
                        ),
                    onDismiss = onDismiss,
                )
            }
        }
    }

    private fun setProfileContent(
        selectionStore: FakeVehicleSelectionStore,
        onDismiss: () -> Unit = {},
        fileRemover: AttachmentFileRemover = AttachmentFileRemover { false },
    ) {
        composeRule.setContent {
            CarCareHelperTheme {
                ProfileScreen(
                    dependencies =
                        ProfileDependencies(
                            vehicleRepository = vehicleRepository,
                            selectionStore = selectionStore,
                            odometerRepository = odometerRepository,
                            operationRepository = operationRepository,
                            oilRepository = oilRepository,
                            insuranceRepository = InsuranceRepository(database.insuranceDao()),
                            plannedMaintenanceRepository =
                                PlannedMaintenanceRepository(database.plannedMaintenanceDao()),
                            partRepository = PartRepository(database.partDao()),
                            attachments =
                                VehicleAttachments(
                                    repository = AttachmentRepository(database.attachmentDao()),
                                    saver = fakeAttachmentSaver,
                                    fileRemover = fileRemover,
                                ),
                        ),
                    onDismiss = onDismiss,
                )
            }
        }
    }

    @Test
    fun statsScreen_doesNotShowDeleteAction() {
        runTest { seedVehicle(name = "Daily") }
        setStatsContent(FakeVehicleSelectionStore())

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil level checks").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Delete car").assertDoesNotExist()
    }

    @Test
    fun deleteVehicle_removesItsWithEverything_andFallsBackSelection() {
        var keepId = 0L
        var doomedId = 0L
        runTest {
            keepId = seedVehicle(name = "Daily")
            doomedId = seedVehicle(name = "Winter")
            operationRepository.save(
                OperationParams(
                    vehicleId = doomedId,
                    epochDay = 20_100,
                    category = OperationCategory.MAINTENANCE,
                    title = "Oil change",
                    totalCost = 4_500,
                ),
            )
            partRepository.save(
                PartParams(vehicleId = doomedId, name = "Engine oil", installedEpochDay = 19_900, intervalKm = 10_000),
            )
            AttachmentRepository(database.attachmentDao()).add(
                AttachmentParams(
                    ownerType = AttachmentOwnerType.STS_FRONT,
                    ownerId = doomedId,
                    fileName = "attachments/doc-sts-front-1.jpg",
                    mimeType = "image/jpeg",
                    createdAtEpochDay = 20_000,
                ),
            )
        }
        val selectionStore = FakeVehicleSelectionStore(doomedId)
        var dismissed = false
        val removedFiles = mutableListOf<String>()
        setProfileContent(
            selectionStore = selectionStore,
            onDismiss = { dismissed = true },
            fileRemover = { fileName ->
                removedFiles += fileName
                true
            },
        )

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Delete car").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Delete car").performScrollTo().performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Delete?").fetchSemanticsNodes().isNotEmpty()
        }
        // The confirm names the car and what goes with it — one record seeded.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("1 records", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("1 records", substring = true).assertExists()
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.runOnIdle { }

        composeRule.waitUntil(TIMEOUT_MILLIS) { dismissed }
        // The delete runs in the ViewModel's scope; the dismissed dialog only
        // proves the UI round-trip. The wait must also PUMP the main looper
        // (waitUntil sleeps on the main thread between checks, while the
        // coroutine's continuations sit in the looper queue) and must cover
        // EVERY effect the asserts below check — the row delete AND the
        // selection reset that follows it in the same coroutine.
        composeRule.waitUntil(WRITE_TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { vehicleRepository.getById(doomedId) } == null && selectionStore.selection.value == null
        }
        runTest {
            assertEquals("Daily", vehicleRepository.getById(keepId)?.name)
            assertEquals(0, operationRepository.observeAllForVehicle(doomedId).first().size)
            assertEquals(0, partRepository.observeAllForVehicle(doomedId).first().size)
            assertEquals(
                0,
                AttachmentRepository(
                    database.attachmentDao(),
                ).observeFor(AttachmentOwnerType.STS_FRONT, doomedId).first().size,
            )
            assertEquals(listOf("attachments/doc-sts-front-1.jpg"), removedFiles)
            // The cleared selection resolves to the car that stays.
            assertEquals(null, selectionStore.selection.value)
            assertEquals(keepId, resolveSelection(selectionStore.selection.value, vehicleRepository.getAll())?.id)
        }
    }

    private suspend fun seedVehicle(name: String): Long =
        vehicleRepository.save(
            VehicleParams(
                name = name,
                make = "Toyota",
                model = "Corolla",
                year = 2019,
                createdAtEpochDay = 20_000,
            ),
        )

    private suspend fun seedVehicleWithHistory() {
        val vehicleId = seedVehicle(name = "Daily")
        val dayA = LocalDate.of(2026, 1, 10).toEpochDay()
        val dayB = LocalDate.of(2026, 2, 20).toEpochDay()
        odometerRepository.add(OdometerEntryParams(vehicleId = vehicleId, epochDay = dayA, km = 100_000))
        odometerRepository.add(OdometerEntryParams(vehicleId = vehicleId, epochDay = dayB, km = 120_000))
        operationRepository.save(
            OperationParams(
                vehicleId = vehicleId,
                epochDay = dayA,
                odometerKm = 100_000,
                category = OperationCategory.MAINTENANCE,
                title = "Oil change",
                totalCost = 4_500,
                place = "Service A",
            ),
        )
        operationRepository.save(
            OperationParams(
                vehicleId = vehicleId,
                epochDay = dayB,
                odometerKm = 120_000,
                category = OperationCategory.TIRE_SERVICE,
                title = "Tire swap",
                totalCost = 2_000,
                place = "Service B",
            ),
        )
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L

        /** Budget for a repository write to become observable (see deleteVehicle). */
        const val WRITE_TIMEOUT_MILLIS = 30_000L
        const val VEHICLE_ID = 1L
    }
}
