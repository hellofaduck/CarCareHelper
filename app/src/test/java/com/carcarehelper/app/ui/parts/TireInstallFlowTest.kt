package com.carcarehelper.app.ui.parts

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.TireSetParams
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
 * End-to-end Compose test of the tire swap flow: install an awaiting set via the
 * dialog and verify the state machine swap, the auto-logged TIRE_SERVICE
 * operation, the odometer entry and the mileage freeze of the old set.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TireInstallFlowTest {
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
    private lateinit var operationRepository: OperationRepository
    private lateinit var tireSetRepository: TireSetRepository

    private var vehicleId: Long = 0L
    private var oldSetId: Long = 0L
    private var newSetId: Long = 0L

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
        tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao())
    }

    @Test
    fun installTireSet_swapsStatuses_logsOperation_andFreezesOldMileage() {
        runTest { seedTwoSets() }
        setPartsContent()

        // The Robolectric viewport is small (320x470), so lazy items below the
        // fold must be scrolled into the composed region before asserting.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Tires").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Michelin", substring = true))
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule
                .onAllNodesWithText("Michelin", substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        // The awaiting set (Michelin) offers "Install"; the installed one does not.
        composeRule.onNodeWithText("Install").performClick()
        composeRule.onNodeWithText("Install tire set").assertIsDisplayed()

        // Swap at 131,000 km (default was the current 130,000 — change it so the
        // freeze is observable once the odometer moves past the swap point).
        composeRule.onNodeWithText("Odometer, km").performTextClearance()
        composeRule.onNodeWithText("Odometer, km").performTextInput("131000")
        composeRule.onNodeWithText("Confirm").performClick()

        // The dialog closes once the swap is persisted.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Install tire set").fetchSemanticsNodes().isEmpty()
        }

        // Statuses swapped: the old (Nokian) set is now AWAITING. Wait for the
        // swap to fully land before asserting — both rows can transiently read
        // "Awaiting" (Nokian already flipped, Michelin not yet recomposed);
        // the settled state has exactly one "Awaiting" row.
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Nokian", substring = true))
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Awaiting").fetchSemanticsNodes().size == 1
        }
        composeRule.onNodeWithText("Awaiting").assertIsDisplayed()

        // Drive on: 140,000 km. The new set accrues 9,000 km...
        runTest {
            odometerRepository.add(
                OdometerEntryParams(
                    vehicleId = vehicleId,
                    epochDay = LocalDate.now().plusDays(5).toEpochDay(),
                    km = 140_000,
                ),
            )
        }
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Michelin", substring = true))
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Mileage 9,000 km").fetchSemanticsNodes().isNotEmpty()
        }
        // ...while the old set stays frozen at 31,000 (131,000 - 100,000).
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Nokian", substring = true))
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Mileage 31,000 km").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Mileage 31,000 km").assertIsDisplayed()

        runTest { verifyPersistedState() }
    }

    private suspend fun verifyPersistedState() {
        val sets = tireSetRepository.observeForVehicle(vehicleId).first()
        val oldSet = sets.first { it.id == oldSetId }
        val newSet = sets.first { it.id == newSetId }
        assertEquals(TireSetStatus.AWAITING, oldSet.status)
        assertEquals(TireSetStatus.INSTALLED, newSet.status)
        assertEquals(131_000, newSet.installedKm)
        // The swap records the old set's exact removal point — the mileage
        // freeze above is now read from the row, not derived.
        assertEquals(LocalDate.now().toEpochDay(), oldSet.removedEpochDay)
        assertEquals(131_000, oldSet.removedKm)
        // The newly mounted set starts a fresh span with no removal point.
        assertNull(newSet.removedEpochDay)
        assertNull(newSet.removedKm)
        // Both points of the swap are history now: the old set's removal, the
        // new set's install — next to the install the old set was seeded with.
        val today = LocalDate.now().toEpochDay()
        assertEquals(
            listOf(true to 100_000, false to 131_000),
            database.tireSetEventDao().getForTireSet(oldSetId).map { it.installed to it.km },
        )
        assertEquals(
            today,
            database
                .tireSetEventDao()
                .getForTireSet(oldSetId)
                .last()
                .epochDay,
        )
        assertEquals(
            listOf(true to 131_000),
            database.tireSetEventDao().getForTireSet(newSetId).map { it.installed to it.km },
        )
        assertEquals(
            today,
            database
                .tireSetEventDao()
                .getForTireSet(newSetId)
                .single()
                .epochDay,
        )

        val operations = operationRepository.observeAllForVehicle(vehicleId).first()
        assertEquals(1, operations.size)
        val swap = operations.single()
        assertEquals(OperationCategory.TIRE_SERVICE, swap.category)
        assertEquals("Tire swap: Michelin Primacy 4", swap.title)
        assertEquals(131_000, swap.odometerKm)

        val odometerEntries = odometerRepository.observeAllForVehicle(vehicleId).first()
        // Seeded 130,000 + swap 131,000 + later 140,000.
        assertEquals(3, odometerEntries.size)
        assertEquals(
            setOf(130_000, 131_000, 140_000),
            odometerEntries.map { it.km }.toSet(),
        )
    }

    private suspend fun seedTwoSets() {
        vehicleId =
            vehicleRepository.save(
                VehicleParams(
                    name = "Daily",
                    make = "Toyota",
                    model = "Corolla",
                    createdAtEpochDay = 20_000,
                ),
            )
        odometerRepository.add(
            OdometerEntryParams(
                vehicleId = vehicleId,
                epochDay = LocalDate.now().toEpochDay(),
                km = 130_000,
            ),
        )
        oldSetId =
            tireSetRepository.save(
                TireSetParams(
                    vehicleId = vehicleId,
                    brand = "Nokian",
                    model = "Hakkapeliitta R3",
                    season = TireSeason.WINTER,
                    status = TireSetStatus.INSTALLED,
                    installedEpochDay = LocalDate.now().minusDays(200).toEpochDay(),
                    installedKm = 100_000,
                ),
            )
        newSetId =
            tireSetRepository.save(
                TireSetParams(
                    vehicleId = vehicleId,
                    brand = "Michelin",
                    model = "Primacy 4",
                    season = TireSeason.SUMMER,
                    status = TireSetStatus.AWAITING,
                ),
            )
    }

    private fun setPartsContent() {
        composeRule.setContent {
            CarCareHelperTheme {
                PartsScreen(
                    dependencies =
                        PartsDependencies(
                            vehicleRepository = vehicleRepository,
                            selectionStore = FakeVehicleSelectionStore(),
                            partRepository = PartRepository(database.partDao()),
                            tireSetRepository = tireSetRepository,
                            odometerRepository = odometerRepository,
                            operationRepository = operationRepository,
                        ),
                )
            }
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
