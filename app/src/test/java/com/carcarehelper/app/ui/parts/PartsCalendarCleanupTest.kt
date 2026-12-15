package com.carcarehelper.app.ui.parts

import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.notifications.CalendarEventCleanup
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

/**
 * The calendar-event cleanup wiring of [PartsViewModel] (issue #30): DELETING
 * a part cleans «part:<id>:» — while «Снять» ([removePart], archive — the
 * event stays) and «Сбросить износ» ([resetPartWear], the row restarts its
 * life) never touch the calendar. The fake records the prefixes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PartsCalendarCleanupTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var partRepository: PartRepository
    private lateinit var viewModel: PartsViewModel
    private var vehicleId = 0L

    /** Prefixes the fake cleaner received, in order. */
    private val cleanedPrefixes = mutableListOf<String>()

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
        partRepository = PartRepository(database.partDao())
        viewModel =
            PartsViewModel(
                PartsDependencies(
                    vehicleRepository = vehicleRepository,
                    selectionStore = FakeVehicleSelectionStore(),
                    partRepository = partRepository,
                    tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao()),
                    odometerRepository = OdometerRepository(database.odometerDao()),
                    operationRepository = OperationRepository(database.operationDao()),
                    calendarEventCleanup =
                        CalendarEventCleanup { keyPrefix -> cleanedPrefixes.add(keyPrefix) },
                ),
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

    /** A part that already left the car — the only kind deletePart accepts. */
    private suspend fun archivedPartId(): Long {
        val id =
            partRepository.save(
                PartParams(
                    vehicleId = vehicleId,
                    name = "Brake pads",
                    installedEpochDay = 20_100,
                    installedKm = 100_000,
                    intervalKm = 30_000,
                    intervalMonths = null,
                ),
            )
        partRepository.markRemoved(id, PartStatus.REMOVED, 20_200, 110_000)
        return id
    }

    @Test
    fun deletePart_cleansItsCalendarEvents_rowGoesToo() =
        runTest(testDispatcher) {
            val partId = archivedPartId()

            viewModel.deletePart(partId)
            advanceUntilIdle()

            assertEquals(listOf("part:$partId:"), cleanedPrefixes)
            assertNull(partRepository.getById(partId))
        }

    @Test
    fun removePart_andResetPartWear_neverTouchTheCalendar() =
        runTest(testDispatcher) {
            val activeId =
                partRepository.save(
                    PartParams(
                        vehicleId = vehicleId,
                        name = "Engine oil",
                        installedEpochDay = 20_100,
                        installedKm = 100_000,
                        intervalKm = 10_000,
                        intervalMonths = null,
                    ),
                )

            viewModel.removePart(activeId, epochDay = 20_200, odometerKm = 110_000)
            advanceUntilIdle()
            viewModel.resetPartWear(activeId)
            advanceUntilIdle()

            assertTrue(cleanedPrefixes.isEmpty())
        }
}
