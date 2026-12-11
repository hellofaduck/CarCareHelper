package com.carcarehelper.app.ui.timeline

import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.repository.MaintenanceRepository
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilCheckParams
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeTimelineSettingsStore
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.concurrent.Executor

/**
 * The "show odometer changes in the timeline" setting of
 * [TimelineViewModel]: standalone readings become their own feed rows (and a
 * reading an operation already carries is never duplicated); switching the
 * setting off drops those rows live while operations stay. The database runs
 * on direct executors so DAO calls complete inline and [advanceUntilIdle]
 * deterministically drains the launched coroutines.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimelineViewModelOdometerChangesTest {
    private val testDispatcher = StandardTestDispatcher()
    private val settingsStore = FakeTimelineSettingsStore()
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var odometerRepository: OdometerRepository
    private lateinit var operationRepository: OperationRepository
    private lateinit var oilRepository: OilRepository
    private lateinit var viewModel: TimelineViewModel
    private var vehicleId = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        val directExecutor = Executor { command -> command.run() }
        database =
            Room
                .inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CarCareDatabase::class.java)
                .setQueryExecutor(directExecutor)
                .setTransactionExecutor(directExecutor)
                .allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
        odometerRepository = OdometerRepository(database.odometerDao())
        operationRepository = OperationRepository(database.operationDao())
        oilRepository = OilRepository(database.oilCheckDao, database.oilReminderDao)
        viewModel =
            TimelineViewModel(
                dependencies =
                    TimelineDependencies(
                        vehicleRepository = vehicleRepository,
                        odometerRepository = odometerRepository,
                        operationRepository = operationRepository,
                        maintenanceRepository = MaintenanceRepository(database.maintenanceDao),
                        oilRepository = OilRepository(database.oilCheckDao, database.oilReminderDao),
                        servicePresetRepository = ServicePresetRepository(database.servicePresetDao()),
                        selectionStore = FakeVehicleSelectionStore(),
                    ),
                timelineSettingsStore = settingsStore,
            )
        vehicleId =
            runBlocking {
                vehicleRepository.save(
                    VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
                )
            }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        database.close()
    }

    @Test
    fun onByDefault_standaloneReadingsBecomeRows_carriedOnesDoNotDuplicate() =
        runTest(testDispatcher) {
            val states = collectStates()
            seedOperationWithItsReading(day = 20_000, km = 100_000)
            addReading(day = 19_950, km = 98_000)
            addReading(day = 20_050, km = 102_000)
            advanceUntilIdle()

            val state = states.last()
            assertEquals(listOf("Oil change"), state.operations.map { operation -> operation.title })
            // Only the two standalone readings — the entry the operation
            // itself recorded is already on its row. Repository order:
            // newest day first.
            assertEquals(listOf(102_000, 98_000), state.odometerChanges.map { entry -> entry.km })
        }

    @Test
    fun switchingOff_dropsOdometerRowsLive_operationsStay() =
        runTest(testDispatcher) {
            val states = collectStates()
            seedOperationWithItsReading(day = 20_000, km = 100_000)
            addReading(day = 20_050, km = 102_000)
            advanceUntilIdle()
            assertEquals(listOf(102_000), states.last().odometerChanges.map { entry -> entry.km })

            settingsStore.setShowOdometerChanges(false)
            advanceUntilIdle()

            val state = states.last()
            assertEquals(emptyList<Any>(), state.odometerChanges)
            assertEquals(listOf("Oil change"), state.operations.map { operation -> operation.title })
            // The reading itself is untouched — only its row disappears.
            assertEquals(2, state.odometerPoints.size)
        }

    @Test
    fun oilCheckWithItsReading_becomesOneCombinedRow_withTheLevelDelta() =
        runTest(testDispatcher) {
            val states = collectStates()
            addReading(day = 19_950, km = 98_000)
            oilRepository.recordCheck(OilCheckParams(vehicleId, 20_100, odometerKm = 100_500, levelPercent = 95))
            addReading(day = 20_100, km = 100_500)
            oilRepository.recordCheck(OilCheckParams(vehicleId, 20_150, odometerKm = 103_200, levelPercent = 75))
            addReading(day = 20_150, km = 103_200)
            advanceUntilIdle()

            val rows =
                timelineRows(
                    operations = states.last().operations,
                    odometerChanges = states.last().odometerChanges,
                    oilChecks = states.last().oilChecks,
                )
            val combined = rows.filterIsInstance<TimelineRow.OilCheckChange>()
            // BOTH readings carrying a check render combined, newest first:
            // −20% vs the 95% before it; the older one has no predecessor
            // with an odometer, so its delta is null.
            assertEquals(listOf(20_150L to -20, 20_100L to null), combined.map { it.epochDay to it.levelDeltaPercent })
            assertEquals(75, combined[0].levelPercent)
            assertEquals(103_200, combined[0].km)
            // The plain readings stayed plain rows.
            assertEquals(listOf(98_000), rows.filterIsInstance<TimelineRow.OdometerChange>().map { it.entry.km })
        }

    @Test
    fun oilCheckWithReading_afterPreviousCheckWithoutOdometer_preservesLevelDelta() =
        runTest(testDispatcher) {
            val states = collectStates()
            val dayX = LocalDate.of(2026, 3, 1).toEpochDay()
            val dayY = LocalDate.of(2026, 3, 21).toEpochDay()
            oilRepository.recordCheck(OilCheckParams(vehicleId, dayX, odometerKm = null, levelPercent = 80))
            oilRepository.recordCheck(OilCheckParams(vehicleId, dayY, odometerKm = 105_000, levelPercent = 60))
            addReading(day = dayY, km = 105_000)
            advanceUntilIdle()

            val rows =
                timelineRows(
                    operations = states.last().operations,
                    odometerChanges = states.last().odometerChanges,
                    oilChecks = states.last().oilChecks,
                )
            val combined = rows.filterIsInstance<TimelineRow.OilCheckChange>()
            assertEquals(1, combined.size)
            assertEquals(dayY, combined[0].epochDay)
            assertEquals(105_000, combined[0].km)
            assertEquals(60, combined[0].levelPercent)
            assertEquals(-20, combined[0].levelDeltaPercent)
        }

    /** Subscribes the WhileSubscribed state flow and records every emission. */
    private fun TestScope.collectStates(): MutableList<TimelineUiState> {
        val states = mutableListOf<TimelineUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.toList(states)
        }
        return states
    }

    private suspend fun seedOperationWithItsReading(
        day: Long,
        km: Int,
    ) {
        operationRepository.save(
            OperationParams(
                vehicleId = vehicleId,
                epochDay = day,
                odometerKm = km,
                category = OperationCategory.MAINTENANCE,
                title = "Oil change",
            ),
        )
        addReading(day, km)
    }

    private suspend fun addReading(
        day: Long,
        km: Int,
    ) {
        odometerRepository.add(
            OdometerEntryParams(
                vehicleId = vehicleId,
                epochDay = day,
                km = km,
            ),
        )
    }
}
