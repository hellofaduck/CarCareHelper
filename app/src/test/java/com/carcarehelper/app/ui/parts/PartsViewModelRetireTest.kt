package com.carcarehelper.app.ui.parts

import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.TireSetEventParams
import com.carcarehelper.app.data.repository.TireSetParams
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.concurrent.Executor

/**
 * Retire capture rules of [PartsViewModel.retireTireSet]: retiring from the
 * car records "now" + the latest known odometer as the removal point; retiring
 * a stored set keeps the removal point its swap already recorded. The
 * database runs on direct executors so DAO calls complete inline and
 * [advanceUntilIdle] deterministically drains the launched coroutines.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PartsViewModelRetireTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var tireSetRepository: TireSetRepository
    private lateinit var odometerRepository: OdometerRepository
    private lateinit var viewModel: PartsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        val directExecutor = Executor { command -> command.run() }
        database =
            Room
                .inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    CarCareDatabase::class.java,
                ).setQueryExecutor(directExecutor)
                .setTransactionExecutor(directExecutor)
                .allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
        tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao())
        odometerRepository = OdometerRepository(database.odometerDao())
        viewModel =
            PartsViewModel(
                PartsDependencies(
                    vehicleRepository = vehicleRepository,
                    selectionStore = FakeVehicleSelectionStore(),
                    partRepository = PartRepository(database.partDao()),
                    tireSetRepository = tireSetRepository,
                    odometerRepository = odometerRepository,
                    operationRepository = OperationRepository(database.operationDao()),
                ),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        database.close()
    }

    @Test
    fun installRetiringOldSet_retiresItAtSwapPoint() =
        runTest(testDispatcher) {
            // installTireSet reads the resolved vehicle from uiState — keep the
            // WhileSubscribed flow alive so the state actually populates.
            backgroundScope.launch { viewModel.uiState.collect {} }
            val vehicleId = seedVehicle()
            advanceUntilIdle()
            val oldId =
                tireSetRepository.save(
                    TireSetParams(
                        vehicleId = vehicleId,
                        brand = "Nokian",
                        season = TireSeason.WINTER,
                        status = TireSetStatus.INSTALLED,
                        installedEpochDay = 19_900,
                        installedKm = 100_000,
                    ),
                )
            val newId =
                tireSetRepository.save(
                    TireSetParams(
                        vehicleId = vehicleId,
                        brand = "Michelin",
                        season = TireSeason.SUMMER,
                        status = TireSetStatus.AWAITING,
                        installedEpochDay = 19_800,
                        installedKm = 90_000,
                    ),
                )

            viewModel.installTireSet(
                setId = newId,
                epochDay = 20_100,
                odometerKm = 131_000,
                operationTitle = "swap",
                oldSetToStorage = false,
            )
            advanceUntilIdle()

            val old = tireSetRepository.getById(oldId)
            assertEquals(TireSetStatus.RETIRED, old?.status)
            assertEquals(20_100L, old?.removedEpochDay)
            assertEquals(131_000, old?.removedKm)
            assertEquals(TireSetStatus.INSTALLED, tireSetRepository.getById(newId)?.status)
        }

    @Test
    fun retireFromInstalled_capturesTodayAndLatestOdometer() =
        runTest(testDispatcher) {
            val vehicleId = seedVehicle()
            odometerRepository.add(
                OdometerEntryParams(vehicleId = vehicleId, epochDay = 20_100, km = 130_000),
            )
            val setId =
                tireSetRepository.save(
                    TireSetParams(
                        vehicleId = vehicleId,
                        brand = "Nokian",
                        season = TireSeason.WINTER,
                        status = TireSetStatus.INSTALLED,
                        installedEpochDay = 19_900,
                        installedKm = 100_000,
                    ),
                )

            viewModel.retireTireSet(setId)
            advanceUntilIdle()

            val retired = tireSetRepository.getById(setId)
            assertEquals(TireSetStatus.RETIRED, retired?.status)
            assertEquals(LocalDate.now().toEpochDay(), retired?.removedEpochDay)
            assertEquals(130_000, retired?.removedKm)
        }

    @Test
    fun retireFromAwaiting_keepsSwapRemovalPoint() =
        runTest(testDispatcher) {
            val vehicleId = seedVehicle()
            val setId =
                tireSetRepository.save(
                    TireSetParams(
                        vehicleId = vehicleId,
                        brand = "Nokian",
                        season = TireSeason.WINTER,
                        status = TireSetStatus.AWAITING,
                        installedEpochDay = 19_900,
                        installedKm = 100_000,
                        removedEpochDay = 20_050,
                        removedKm = 120_000,
                    ),
                )

            viewModel.retireTireSet(setId)
            advanceUntilIdle()

            val retired = tireSetRepository.getById(setId)
            assertEquals(TireSetStatus.RETIRED, retired?.status)
            assertEquals(20_050L, retired?.removedEpochDay)
            assertEquals(120_000, retired?.removedKm)
        }

    @Test
    fun retireNeverMountedSet_leavesRemovalPointNull() =
        runTest(testDispatcher) {
            val vehicleId = seedVehicle()
            val setId =
                tireSetRepository.save(
                    TireSetParams(
                        vehicleId = vehicleId,
                        brand = "Michelin",
                        season = TireSeason.SUMMER,
                        status = TireSetStatus.AWAITING,
                    ),
                )

            viewModel.retireTireSet(setId)
            advanceUntilIdle()

            val retired = tireSetRepository.getById(setId)
            assertEquals(TireSetStatus.RETIRED, retired?.status)
            assertNull(retired?.removedEpochDay)
            assertNull(retired?.removedKm)
        }

    private suspend fun seedVehicle(): Long =
        vehicleRepository.save(
            VehicleParams(
                name = "Daily",
                make = "Toyota",
                model = "Corolla",
                createdAtEpochDay = 20_000,
            ),
        )

    @Test
    fun retireFromInstalled_keepsTheRemovalInTheHistory() =
        runTest(testDispatcher) {
            backgroundScope.launch { viewModel.uiState.collect {} }
            val vehicleId = seedVehicle()
            odometerRepository.add(OdometerEntryParams(vehicleId = vehicleId, epochDay = 20_000, km = 128_000))
            advanceUntilIdle()
            val setId =
                tireSetRepository.save(
                    TireSetParams(
                        vehicleId = vehicleId,
                        brand = "Nokian",
                        season = TireSeason.WINTER,
                        status = TireSetStatus.INSTALLED,
                        installedEpochDay = 19_900,
                        installedKm = 100_000,
                        history =
                            listOf(
                                TireSetEventParams(epochDay = 19_000, installed = true, km = 70_000),
                                TireSetEventParams(epochDay = 19_180, installed = false, km = 76_000),
                                TireSetEventParams(epochDay = 19_900, installed = true, km = 100_000),
                            ),
                    ),
                )
            advanceUntilIdle()

            viewModel.retireTireSet(setId = setId)
            advanceUntilIdle()

            val history = database.tireSetEventDao().getForTireSet(setId)
            assertEquals(listOf(true, false, true, false), history.map { it.installed })
            assertEquals(LocalDate.now().toEpochDay(), history.last().epochDay)
            assertEquals(128_000, history.last().km)
        }
}
