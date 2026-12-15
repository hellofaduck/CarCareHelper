package com.carcarehelper.app.ui.timeline

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeTimelineSettingsStore
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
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
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The planned block at the top of the Timeline: future-dated records render
 * under the «Planned» header (rows in italic), ABOVE the intact history feed
 * with a divider closing the block — and the whole block stays hidden when
 * nothing is planned. In-memory Room repositories, same pattern as
 * TimelineScreenTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimelineScreenPlannedBlockTest {
    private val composeRule = createComposeRule()

    /** Same teardown-race guard as TimelineScreenTest (issue #25's flake). */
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
    fun plannedBlock_futureRecord_rendersHeaderAndRow_aboveIntactHistory() {
        val futureDay = LocalDate.now().plusDays(7)
        val pastDay = LocalDate.now().minusDays(3)
        runTest {
            seedVehicleWithOdometer()
            seedOperation(futureDay, "Future service")
            seedOperation(pastDay, "Past service")
        }
        setTimelineContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Future service").fetchSemanticsNodes().isNotEmpty()
        }
        // The planned block opens the list: its header and the future-dated
        // record are on screen at scroll 0, while the history record is not
        // even composed (the LazyList window ends right after the planned
        // block) — the planned block sits ABOVE the history feed.
        composeRule.onNodeWithText("Planned").assertIsDisplayed()
        composeRule.onNodeWithText("Future service").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Past service").fetchSemanticsNodes().isEmpty())

        // Scrolling DOWN is what reveals the history, and it keeps its
        // grouping unchanged: the past day still opens its year — the ONLY
        // year header, the planned block adds none — and its date header
        // renders exactly once.
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Past service"))
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Past service").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Past service").assertIsDisplayed()
        assertEquals(1, composeRule.onAllNodesWithText("${pastDay.year}").fetchSemanticsNodes().size)
        val pastDateText = formatEpochDay(pastDay.toEpochDay())
        assertEquals(1, composeRule.onAllNodesWithText(pastDateText).fetchSemanticsNodes().size)
    }

    @Test
    fun plannedBlock_noFutureRecords_headerHidden() {
        runTest {
            seedVehicleWithOdometer()
            seedOperation(LocalDate.now().minusDays(3), "Past service")
        }
        setTimelineContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Past service").fetchSemanticsNodes().isNotEmpty()
        }
        // History-only feed: the whole planned block stays hidden — no header,
        // nothing to separate from the history.
        composeRule.onNodeWithText("Planned").assertDoesNotExist()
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

    private suspend fun seedVehicleWithOdometer() {
        seededVehicleId =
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
                vehicleId = seededVehicleId,
                epochDay = LocalDate.now().minusDays(10).toEpochDay(),
                km = 100_000,
            ),
        )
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

    private companion object {
        const val TIMEOUT_MILLIS = 30_000L
    }
}
