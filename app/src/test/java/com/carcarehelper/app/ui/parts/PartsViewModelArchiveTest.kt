package com.carcarehelper.app.ui.parts

import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
import java.time.LocalDate
import java.util.concurrent.Executor

/**
 * «Снять» and «Сбросить износ» of [PartsViewModel]: the part leaves for the
 * archive with its removal point, the reset restarts the same row's service
 * life in place, and a repeated action on a part that already came off
 * changes nothing. The database runs on direct executors so DAO calls
 * complete inline and [advanceUntilIdle] deterministically drains the
 * launched coroutines.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PartsViewModelArchiveTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var partRepository: PartRepository
    private lateinit var odometerRepository: OdometerRepository
    private lateinit var viewModel: PartsViewModel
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
        partRepository = PartRepository(database.partDao())
        odometerRepository = OdometerRepository(database.odometerDao())
        viewModel =
            PartsViewModel(
                PartsDependencies(
                    vehicleRepository = vehicleRepository,
                    selectionStore = FakeVehicleSelectionStore(),
                    partRepository = partRepository,
                    tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao()),
                    odometerRepository = odometerRepository,
                    operationRepository = OperationRepository(database.operationDao()),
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

    @Test
    fun remove_keepsTheRemovalPoint_andLogsTheOdometerTypedThere() =
        runTest(testDispatcher) {
            val partId = savePart()

            viewModel.removePart(partId, epochDay = 20_150, odometerKm = 128_000)
            advanceUntilIdle()

            val part = partRepository.getById(partId) ?: error("part gone")
            assertEquals(PartStatus.REMOVED, part.status)
            assertEquals(20_150L, part.removedEpochDay)
            assertEquals(128_000, part.removedKm)
            // 128,000 is a new reading: it becomes the baseline for every other part.
            assertEquals(listOf(128_000), odometerRepository.observeAllForVehicle(vehicleId).first().map { it.km })
        }

    @Test
    fun remove_withoutOdometer_leavesItUnknown() =
        runTest(testDispatcher) {
            val partId = savePart()

            viewModel.removePart(partId, epochDay = 20_150, odometerKm = null)
            advanceUntilIdle()

            val part = partRepository.getById(partId) ?: error("part gone")
            assertEquals(PartStatus.REMOVED, part.status)
            assertEquals(20_150L, part.removedEpochDay)
            assertNull(part.removedKm)
            assertEquals(0, odometerRepository.observeAllForVehicle(vehicleId).first().size)
        }

    @Test
    fun resetWear_restartsTheServiceLife_inPlace() =
        runTest(testDispatcher) {
            val partId = savePart()
            odometerRepository.add(
                OdometerEntryParams(vehicleId = vehicleId, epochDay = 20_200, km = 128_000),
            )

            viewModel.resetPartWear(partId)
            advanceUntilIdle()

            // The same row, serviced: install point moved to today and the
            // current odometer, everything else — status included — untouched.
            val part = partRepository.getById(partId) ?: error("part gone")
            assertEquals(LocalDate.now().toEpochDay(), part.installedEpochDay)
            assertEquals(128_000, part.installedKm)
            assertEquals(PartStatus.ACTIVE, part.status)
            assertEquals("Engine oil", part.name)
            assertEquals("engine", part.tag)
            assertEquals(10_000, part.intervalKm)
            assertEquals(12, part.intervalMonths)
            assertEquals("5W-30", part.notes)
            assertNull(part.removedEpochDay)
            assertNull(part.removedKm)
            // Nothing was archived and no row was created; the reset is not an
            // odometer sighting either, so it logs no reading.
            assertEquals(1, partRepository.getAll().size)
            assertEquals(listOf(128_000), odometerRepository.observeAllForVehicle(vehicleId).first().map { it.km })
        }

    @Test
    fun resetWear_withoutAnyReading_clearsTheInstallOdometer() =
        runTest(testDispatcher) {
            val partId = savePart()

            viewModel.resetPartWear(partId)
            advanceUntilIdle()

            // No odometer log: the "current" reading is unknown, so the fresh
            // install point has none either.
            val part = partRepository.getById(partId) ?: error("part gone")
            assertEquals(LocalDate.now().toEpochDay(), part.installedEpochDay)
            assertNull(part.installedKm)
            assertEquals(PartStatus.ACTIVE, part.status)
        }

    @Test
    fun remove_twice_leavesAPartThatAlreadyCameOffAlone() =
        runTest(testDispatcher) {
            val partId = savePart()
            viewModel.removePart(partId, epochDay = 20_150, odometerKm = 128_000)
            advanceUntilIdle()

            // A second tap on the stale card must not rewrite the removal point.
            viewModel.removePart(partId, epochDay = 20_400, odometerKm = 140_000)
            advanceUntilIdle()

            val part = partRepository.getAll().single()
            assertEquals(20_150L, part.removedEpochDay)
            assertEquals(128_000, part.removedKm)
        }

    @Test
    fun resetWear_leavesAPartThatAlreadyCameOffAlone() =
        runTest(testDispatcher) {
            val partId = savePart()
            viewModel.removePart(partId, epochDay = 20_150, odometerKm = 128_000)
            advanceUntilIdle()

            // A stale tap on the archived card must not revive it.
            viewModel.resetPartWear(partId)
            advanceUntilIdle()

            val part = partRepository.getAll().single()
            assertEquals(PartStatus.REMOVED, part.status)
            assertEquals(19_900L, part.installedEpochDay)
            assertEquals(100_000, part.installedKm)
            assertEquals(20_150L, part.removedEpochDay)
        }

    @Test
    fun editingAnArchivedPart_keepsItsRemovalPoint() =
        runTest(testDispatcher) {
            val partId = savePart()
            viewModel.removePart(partId, epochDay = 20_150, odometerKm = 128_000)
            advanceUntilIdle()
            val archived = partRepository.getById(partId) ?: error("part gone")

            // What the edit form hands back: the row with one field changed,
            // everything else — the removal point included — carried along.
            viewModel.savePart(archived.copy(name = "Old oil").toParams())
            advanceUntilIdle()

            val part = partRepository.getById(partId) ?: error("part gone")
            assertEquals("Old oil", part.name)
            assertEquals("engine", part.tag)
            assertEquals(PartStatus.REMOVED, part.status)
            assertEquals(20_150L, part.removedEpochDay)
            assertEquals(128_000, part.removedKm)
        }

    @Test
    fun state_splitsActivePartsFromTheArchive_mostRecentRemovalFirst() {
        val today = LocalDate.now()
        val vehicle =
            VehicleEntity(
                id = vehicleId,
                name = "Daily",
                make = "Toyota",
                model = "Corolla",
                createdAtEpochDay = 20_000,
            )

        val state =
            buildPartsUiState(
                vehicle = vehicle,
                parts =
                    listOf(
                        part(
                            id = 1,
                            name = "Cabin filter",
                            status = PartStatus.ACTIVE,
                            installed = 20_100,
                            installedKm = 129_000,
                        ),
                        part(
                            id = 2,
                            name = "Old oil",
                            status = PartStatus.REPLACED,
                            installed = 19_100,
                            removed = 19_400,
                        ),
                        part(
                            id = 3,
                            name = "Older oil",
                            status = PartStatus.REPLACED,
                            installed = 18_100,
                            removed = 19_000,
                        ),
                        part(id = 4, name = "Wipers", status = PartStatus.REMOVED, installed = 17_500, removed = null),
                        part(
                            id = 5,
                            name = "Engine oil",
                            status = PartStatus.ACTIVE,
                            installed = 20_150,
                            installedKm = 125_000,
                        ),
                    ),
                tireSets = emptyList(),
                tireEvents = emptyList(),
                odometerEntries = listOf(OdometerEntryEntity(vehicleId = vehicleId, epochDay = 20_200, km = 130_000)),
                today = today,
            )

        // Most worn on top: the oil ran 5,000 of its 10,000, the filter 1,000.
        assertEquals(listOf("Engine oil", "Cabin filter"), state.parts.map { it.entity.name })
        assertEquals(
            listOf("Old oil", "Older oil", "Wipers"),
            state.archivedParts.map { it.entity.name },
        )
        // The archive is sorted by its own dates; the editor finds a part wherever it lives.
        assertEquals("Older oil", state.part(state.archivedParts[1].entity.id)?.name)
        assertNull(state.part(0L))
    }

    private suspend fun savePart(): Long =
        partRepository.save(
            PartParams(
                vehicleId = vehicleId,
                name = "Engine oil",
                tag = "engine",
                installedEpochDay = 19_900,
                installedKm = 100_000,
                intervalKm = 10_000,
                intervalMonths = 12,
                notes = "5W-30",
            ),
        )

    private fun part(
        id: Long,
        name: String,
        status: PartStatus,
        installed: Long,
        installedKm: Int = 90_000,
        removed: Long? = null,
    ) = PartEntity(
        id = id,
        vehicleId = vehicleId,
        name = name,
        installedEpochDay = installed,
        installedKm = installedKm,
        intervalKm = 10_000,
        status = status,
        removedEpochDay = removed,
        removedKm = removed?.let { 96_000 },
    )
}
