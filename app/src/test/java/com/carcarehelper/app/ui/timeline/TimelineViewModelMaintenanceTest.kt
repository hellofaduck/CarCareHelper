package com.carcarehelper.app.ui.timeline

import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.repository.MaintenanceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeTimelineSettingsStore
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.Executor

/**
 * The [TimelineViewModel] save path for «ТО» events: saving an operation with
 * the maintenance flag ON runs the transactional reset through the
 * repository — every routine ACTIVE part restarts its install point from the
 * event — while a plain save leaves the parts alone. The database runs on
 * direct executors so DAO calls complete inline and [advanceUntilIdle]
 * deterministically drains the ViewModel's launched coroutines.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimelineViewModelMaintenanceTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var database: CarCareDatabase
    private lateinit var viewModel: TimelineViewModel
    private lateinit var partRepository: PartRepository
    private var vehicleId: Long = 0L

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
        vehicleId =
            runBlocking {
                VehicleRepository(database.vehicleDao()).save(
                    VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
                )
            }
        partRepository = PartRepository(database.partDao())
        viewModel =
            TimelineViewModel(
                dependencies =
                    TimelineDependencies(
                        vehicleRepository = VehicleRepository(database.vehicleDao()),
                        odometerRepository = OdometerRepository(database.odometerDao()),
                        operationRepository = OperationRepository(database.operationDao()),
                        maintenanceRepository = MaintenanceRepository(database.maintenanceDao),
                        oilRepository = OilRepository(database.oilCheckDao, database.oilReminderDao),
                        servicePresetRepository = ServicePresetRepository(database.servicePresetDao()),
                        selectionStore = FakeVehicleSelectionStore(),
                    ),
                timelineSettingsStore = FakeTimelineSettingsStore(),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        database.close()
    }

    @Test
    fun saveOperation_markedMaintenance_resetsRoutineParts() =
        runTest(testDispatcher) {
            val routine =
                partRepository.save(
                    PartParams(
                        vehicleId = vehicleId,
                        name = "Engine oil",
                        installedEpochDay = 19_000L,
                        installedKm = 90_000,
                        intervalKm = 10_000,
                        isRoutineService = true,
                    ),
                )
            val plain =
                partRepository.save(
                    PartParams(
                        vehicleId = vehicleId,
                        name = "Brake pads",
                        installedEpochDay = 18_000L,
                        installedKm = 80_000,
                        intervalKm = 20_000,
                    ),
                )

            viewModel.saveOperation(
                OperationParams(
                    vehicleId = vehicleId,
                    epochDay = 20_050,
                    odometerKm = 120_000,
                    category = OperationCategory.MAINTENANCE,
                    title = "ТО-4",
                    isMaintenance = true,
                ),
            )
            advanceUntilIdle()

            // The routine part restarts from the event; the plain part keeps
            // its baseline (and stays ACTIVE — no new row was created).
            assertEquals(20_050L, partRepository.getById(routine)?.installedEpochDay)
            assertEquals(120_000, partRepository.getById(routine)?.installedKm)
            assertEquals(PartStatus.ACTIVE, partRepository.getById(routine)?.status)
            assertEquals(18_000L, partRepository.getById(plain)?.installedEpochDay)
            assertEquals(80_000, partRepository.getById(plain)?.installedKm)
        }

    @Test
    fun saveOperation_plainRecord_keepsEveryPart() =
        runTest(testDispatcher) {
            val routine =
                partRepository.save(
                    PartParams(
                        vehicleId = vehicleId,
                        name = "Engine oil",
                        installedEpochDay = 19_000L,
                        installedKm = 90_000,
                        intervalKm = 10_000,
                        isRoutineService = true,
                    ),
                )

            viewModel.saveOperation(
                OperationParams(
                    vehicleId = vehicleId,
                    epochDay = 20_050,
                    odometerKm = 120_000,
                    category = OperationCategory.REPAIR,
                    title = "Body repair",
                ),
            )
            advanceUntilIdle()

            assertEquals(19_000L, partRepository.getById(routine)?.installedEpochDay)
            assertEquals(90_000, partRepository.getById(routine)?.installedKm)
        }

    @Test
    fun saveOperation_maintenanceWithoutOdometer_clearsKmBaselineOnly() =
        runTest(testDispatcher) {
            val routine =
                partRepository.save(
                    PartParams(
                        vehicleId = vehicleId,
                        name = "Engine oil",
                        installedEpochDay = 19_000L,
                        installedKm = 90_000,
                        intervalKm = 10_000,
                        isRoutineService = true,
                    ),
                )

            viewModel.saveOperation(
                OperationParams(
                    vehicleId = vehicleId,
                    epochDay = 20_050,
                    odometerKm = null,
                    category = OperationCategory.MAINTENANCE,
                    title = "ТО",
                    isMaintenance = true,
                ),
            )
            advanceUntilIdle()

            assertEquals(20_050L, partRepository.getById(routine)?.installedEpochDay)
            assertNull(partRepository.getById(routine)?.installedKm)
        }
}
