package com.carcarehelper.app.ui.parts

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.flow.first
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
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The part lifecycle on the Parts tab, backed by an in-memory Room database:
 * edit in place, «Сбросить износ», «Снять» with the replacement it offers,
 * and the archive that keeps what came off together with its install/removal
 * span.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PartLifecycleTest {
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
    private lateinit var odometerRepository: OdometerRepository
    private lateinit var partRepository: PartRepository
    private var vehicleId = 0L

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CarCareDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
        odometerRepository = OdometerRepository(database.odometerDao())
        partRepository = PartRepository(database.partDao())
        runTest { vehicleId = seedVehicleAndOdometer() }
    }

    @Test
    fun edit_changesEveryField_ofTheSameRow() {
        runTest {
            partRepository.save(
                PartParams(
                    vehicleId = vehicleId,
                    name = "Engine oil",
                    tag = "engine",
                    installedEpochDay = LocalDate.now().minusDays(30).toEpochDay(),
                    installedKm = 100_000,
                    intervalKm = 10_000,
                    notes = "before",
                ),
            )
        }
        setPartsContent()
        waitForText("Engine oil")

        composeRule.onNodeWithContentDescription("Edit part").performScrollTo().performClick()
        composeRule.onNodeWithText("Edit part").assertIsDisplayed()
        composeRule.onNodeWithText("Name").performTextReplacement("Coolant")
        composeRule.onNodeWithText("Tag (optional)").performTextReplacement("cooling")
        composeRule.onNodeWithText("Interval, km (optional)").performTextReplacement("15000")
        composeRule.onNodeWithText("Interval, months (optional)").performTextReplacement("18")
        composeRule.onNodeWithText("Odometer at install, km (optional)").performTextReplacement("101000")
        composeRule.onNodeWithText("Notes (optional)").performTextReplacement("after")
        composeRule.onNodeWithText("Save").performClick()

        waitForText("Coolant")
        runTest {
            val part = partRepository.getAll().single()
            assertEquals("Coolant", part.name)
            assertEquals("cooling", part.tag)
            assertEquals(15_000, part.intervalKm)
            assertEquals(18, part.intervalMonths)
            assertEquals(101_000, part.installedKm)
            assertEquals("after", part.notes)
            assertEquals(PartStatus.ACTIVE, part.status)
            // An installed part has no removal point to keep.
            assertNull(part.removedEpochDay)
            assertNull(part.removedKm)
        }
    }

    @Test
    fun resetWear_restartsTheServiceLife_onTheSameRow() {
        runTest {
            partRepository.save(
                PartParams(
                    vehicleId = vehicleId,
                    name = "Engine oil",
                    tag = "engine",
                    installedEpochDay = LocalDate.now().minusDays(30).toEpochDay(),
                    installedKm = 100_000,
                    intervalKm = 10_000,
                    intervalMonths = 12,
                    notes = "5W-30",
                ),
            )
        }
        setPartsContent()
        waitForText("Engine oil")

        composeRule.onNodeWithText("Reset wear").performScrollTo().performClick()

        // Fresh install point at today's odometer: the full 10,000 km again
        // (the remaining text reads "10,000 km · ~12 mo. left" now).
        waitForText("10,000 km")
        runTest {
            // The same row, nothing archived, no copy mounted.
            val part = partRepository.getAll().single()
            assertEquals(PartStatus.ACTIVE, part.status)
            assertEquals("Engine oil", part.name)
            assertEquals("engine", part.tag)
            assertEquals(10_000, part.intervalKm)
            assertEquals(12, part.intervalMonths)
            assertEquals("5W-30", part.notes)
            assertEquals(LocalDate.now().toEpochDay(), part.installedEpochDay)
            assertEquals(CURRENT_KM, part.installedKm)
            assertNull(part.removedEpochDay)
            // The reset is not an odometer sighting: nothing new to log.
            assertEquals(1, odometerRepository.observeAllForVehicle(vehicleId).first().size)
        }
        composeRule.onAllNodesWithText("Archive (1)").assertCountEquals(0)
    }

    @Test
    fun remove_archivesThePart_offersAPrefilledReplacement_whichCanBeSkipped() {
        runTest { saveOilPart() }
        setPartsContent()
        waitForText("Engine oil")

        composeRule.onNodeWithText("Remove").performScrollTo().performClick()
        dialogText("Remove part?").assertIsDisplayed()
        dialogText("Remove").performClick()

        // The offer: the same-type form, prefilled from the part just removed.
        waitForText("Install a replacement part?")
        composeRule.onNode(hasText("Name") and hasText("Engine oil")).assertExists()
        composeRule.onNodeWithText("Skip").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Install a replacement part?").fetchSemanticsNodes().isEmpty()
        }

        waitForText("Archive (1)")
        runTest {
            val part = partRepository.getAll().single()
            assertEquals(PartStatus.REMOVED, part.status)
            assertEquals(LocalDate.now().toEpochDay(), part.removedEpochDay)
            assertEquals(CURRENT_KM, part.removedKm)
        }
    }

    @Test
    fun remove_replacementForm_installsThePrefilledPart_atTheRemovalPoint() {
        runTest { saveOilPart() }
        setPartsContent()
        waitForText("Engine oil")

        composeRule.onNodeWithText("Remove").performScrollTo().performClick()
        dialogText("Remove part?").assertIsDisplayed()
        // Removed at 106,000 — a fresher reading than the log knows.
        composeRule.onNodeWithText("Odometer at removal, km (optional)").performTextReplacement("106000")
        dialogText("Remove").performClick()

        waitForText("Install a replacement part?")
        composeRule.onNodeWithText("Name").performTextReplacement("Engine oil 5W-40")
        composeRule.onNodeWithText("Install").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Install a replacement part?").fetchSemanticsNodes().isEmpty()
        }
        runTest {
            val parts = partRepository.getAll().sortedBy { it.id }
            assertEquals(listOf(PartStatus.REMOVED, PartStatus.ACTIVE), parts.map { it.status })
            assertEquals(106_000, parts[0].removedKm)
            assertEquals("Engine oil 5W-40", parts[1].name)
            assertEquals("engine", parts[1].tag)
            assertEquals(10_000, parts[1].intervalKm)
            assertEquals(LocalDate.now().toEpochDay(), parts[1].installedEpochDay)
            assertEquals(106_000, parts[1].installedKm)
            // The reading typed at the removal is worth keeping.
            assertEquals(
                setOf(CURRENT_KM, 106_000),
                odometerRepository
                    .observeAllForVehicle(vehicleId)
                    .first()
                    .map { it.km }
                    .toSet(),
            )
        }
    }

    @Test
    fun removal_ondometerBelowTheInstall_isRejected() {
        runTest {
            // Installed at a reading above the latest one in the log.
            partRepository.save(
                PartParams(
                    vehicleId = vehicleId,
                    name = "Cabin filter",
                    installedEpochDay = LocalDate.now().minusDays(10).toEpochDay(),
                    installedKm = 110_000,
                ),
            )
        }
        setPartsContent()
        waitForText("Cabin filter")

        composeRule.onNodeWithText("Remove").performScrollTo().performClick()
        dialogText("Remove").performClick()

        composeRule.onNodeWithText("The odometer is below the install reading").assertIsDisplayed()
        composeRule.onNodeWithText("Remove part?").assertIsDisplayed()
        runTest {
            val part = partRepository.getAll().single()
            assertEquals(PartStatus.ACTIVE, part.status)
            assertNull(part.removedEpochDay)
        }
    }

    @Test
    fun archive_opensOnRequest_andListsTheSpanEachPartRan() {
        runTest {
            partRepository.save(
                PartParams(
                    vehicleId = vehicleId,
                    name = "Old brake pads",
                    tag = "brakes",
                    installedEpochDay = LocalDate.now().minusDays(300).toEpochDay(),
                    installedKm = 90_000,
                    status = PartStatus.REPLACED,
                    removedEpochDay = LocalDate.now().minusDays(30).toEpochDay(),
                    removedKm = 96_800,
                ),
            )
        }
        setPartsContent()
        waitForText("Archive (1)")

        // Collapsed by default: nothing of the archived part is on screen.
        composeRule.onAllNodesWithText("Old brake pads").assertCountEquals(0)
        composeRule.onNodeWithText("Archive (1)").performClick()

        waitForText("Old brake pads")
        composeRule.onNodeWithText("Replaced").assertIsDisplayed()
        composeRule.onNodeWithText("Installed", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Removed", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Ran 6,800 km").assertIsDisplayed()
    }

    private suspend fun saveOilPart() {
        partRepository.save(
            PartParams(
                vehicleId = vehicleId,
                name = "Engine oil",
                tag = "engine",
                installedEpochDay = LocalDate.now().minusDays(30).toEpochDay(),
                installedKm = 100_000,
                intervalKm = 10_000,
                intervalMonths = 12,
            ),
        )
    }

    private suspend fun seedVehicleAndOdometer(): Long {
        val id =
            vehicleRepository.save(
                VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
            )
        odometerRepository.add(
            OdometerEntryParams(vehicleId = id, epochDay = LocalDate.now().toEpochDay(), km = CURRENT_KM),
        )
        return id
    }

    private fun setPartsContent() {
        composeRule.setContent {
            CarCareHelperTheme {
                PartsScreen(
                    dependencies =
                        PartsDependencies(
                            vehicleRepository = vehicleRepository,
                            selectionStore = FakeVehicleSelectionStore(),
                            partRepository = partRepository,
                            tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao()),
                            odometerRepository = odometerRepository,
                            operationRepository = OperationRepository(database.operationDao()),
                        ),
                )
            }
        }
    }

    /** A text inside the open dialog — the card behind it can carry the same label. */
    private fun dialogText(text: String) =
        composeRule.onNode(hasText(text) and hasAnyAncestor(isDialog()), useUnmergedTree = true)

    /** The lazy list only composes what fits; wait for a node instead of assuming it. */
    private fun waitForText(text: String) {
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
        const val CURRENT_KM = 105_000
    }
}
