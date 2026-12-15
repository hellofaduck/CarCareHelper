package com.carcarehelper.app.ui.profile

import android.net.Uri
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.notifications.CalendarEventCleanup
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
 * The oil half of [ProfileViewModel] without Compose (pattern of
 * [ProfileViewModelDeleteTest]): the interval selector persists the config
 * (null = off), «Записать проверку» appends a check, and the repository
 * streams both newest-first — the raw material the section's history rows
 * and consumption hints are built from. The section carries measurement
 * notifications only: the oil-change proposal moved to the Plan tab
 * (see ui/plan/OilPlanProposalViewModelTest).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProfileOilViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var database: CarCareDatabase
    private lateinit var odometerRepository: OdometerRepository
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var oilRepository: OilRepository
    private lateinit var selectionStore: FakeVehicleSelectionStore
    private lateinit var viewModel: ProfileViewModel
    private var vehicleId: Long = 0L

    /** Prefixes the fake calendar-event cleaner received, in order (issue #30). */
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
        oilRepository = OilRepository(database.oilCheckDao, database.oilReminderDao)
        odometerRepository = OdometerRepository(database.odometerDao())
        selectionStore = FakeVehicleSelectionStore(null)
        viewModel =
            ProfileViewModel(
                ProfileDependencies(
                    vehicleRepository = vehicleRepository,
                    selectionStore = selectionStore,
                    odometerRepository = OdometerRepository(database.odometerDao()),
                    operationRepository = OperationRepository(database.operationDao()),
                    oilRepository = oilRepository,
                    insuranceRepository = InsuranceRepository(database.insuranceDao()),
                    plannedMaintenanceRepository =
                        PlannedMaintenanceRepository(database.plannedMaintenanceDao()),
                    partRepository = PartRepository(database.partDao()),
                    attachments =
                        VehicleAttachments(
                            repository = AttachmentRepository(database.attachmentDao()),
                            saver = AttachmentSaver { _: Uri, _: String, _: String? -> null },
                            fileRemover = { true },
                        ),
                    calendarEventCleanup =
                        CalendarEventCleanup { keyPrefix -> cleanedPrefixes.add(keyPrefix) },
                ),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        database.close()
    }

    @Test
    fun intervalChanges_persistThroughTheViewModel_nullTurnsTheReminderOff() =
        runTest(testDispatcher) {
            seedVehicle()
            assertNull(oilRepository.reminderForVehicle(vehicleId))

            viewModel.setOilReminderInterval(vehicleId, 30)
            advanceUntilIdle()
            assertEquals(30, oilRepository.reminderForVehicle(vehicleId)?.intervalDays)

            viewModel.setOilReminderInterval(vehicleId, 7)
            advanceUntilIdle()
            assertEquals(7, oilRepository.reminderForVehicle(vehicleId)?.intervalDays)

            viewModel.setOilReminderInterval(vehicleId, null)
            advanceUntilIdle()
            assertNull(oilRepository.reminderForVehicle(vehicleId))
        }

    @Test
    fun turningTheOilReminderOff_cleansItsCalendarEvents() =
        runTest(testDispatcher) {
            seedVehicle()

            // Switching days (the row survives) must NOT touch the calendar…
            viewModel.setOilReminderInterval(vehicleId, 30)
            advanceUntilIdle()
            assertTrue(cleanedPrefixes.isEmpty())

            // …while turning the reminder OFF deletes the config row — and
            // with it the event the reminder produced (issue #30).
            viewModel.setOilReminderInterval(vehicleId, null)
            advanceUntilIdle()
            assertEquals(listOf("oil:$vehicleId:"), cleanedPrefixes)
        }

    @Test
    fun intervalKm_persistsThroughTheViewModel_andSurvivesDayChanges() =
        runTest(testDispatcher) {
            seedVehicle()

            // Reminder off: no config row to extend, the km write is a no-op.
            viewModel.setOilReminderIntervalKm(vehicleId, 10_000)
            advanceUntilIdle()
            assertNull(oilRepository.reminderForVehicle(vehicleId))

            // Reminder on: the km interval persists and the overview streams it.
            viewModel.setOilReminderInterval(vehicleId, 14)
            viewModel.setOilReminderIntervalKm(vehicleId, 10_000)
            advanceUntilIdle()
            val overview = oilRepository.observeOverviewForVehicle(vehicleId).first()
            assertEquals(14, overview.reminderIntervalDays)
            assertEquals(10_000, overview.reminderIntervalKm)

            // Changing the days keeps the km interval; null clears only the km.
            viewModel.setOilReminderInterval(vehicleId, 30)
            advanceUntilIdle()
            assertEquals(10_000, oilRepository.reminderForVehicle(vehicleId)?.intervalKm)
            viewModel.setOilReminderIntervalKm(vehicleId, null)
            advanceUntilIdle()
            assertEquals(30, oilRepository.reminderForVehicle(vehicleId)?.intervalDays)
            assertNull(oilRepository.reminderForVehicle(vehicleId)?.intervalKm)
        }

    @Test
    fun recordedChecks_append_andStreamNewestFirst() =
        runTest(testDispatcher) {
            seedVehicle()
            viewModel.recordOilCheck(
                vehicleId,
                OilCheckInput(epochDay = 20_100, odometerKm = 131_000, levelPercent = 95),
            )
            advanceUntilIdle()
            viewModel.recordOilCheck(
                vehicleId,
                OilCheckInput(epochDay = 20_142, odometerKm = 134_100, levelPercent = 80),
            )
            advanceUntilIdle()

            val checks = oilRepository.observeOverviewForVehicle(vehicleId).first().checks
            assertEquals(listOf(20_142L, 20_100L), checks.map { it.epochDay })
            // The display rows carry the simple delta on the newer check only.
            val rows = oilCheckRows(checks)
            assertNull(rows[1].delta)
            val delta = rows[0].delta
            assertEquals(-15, delta?.levelPercent)
            assertEquals(42L, delta?.days)
            assertEquals(3_100, delta?.km)
        }

    @Test
    fun higherOdometer_updatesTheCarsOdometerLog_lowerOrEqualDoNot() =
        runTest(testDispatcher) {
            seedVehicle()
            odometerRepository.add(OdometerEntryParams(vehicleId = vehicleId, epochDay = 20_080, km = 130_000))
            advanceUntilIdle()

            // Equal and lower readings leave the odometer log alone.
            viewModel.recordOilCheck(
                vehicleId,
                OilCheckInput(epochDay = 20_100, odometerKm = 130_000, levelPercent = 95),
            )
            viewModel.recordOilCheck(
                vehicleId,
                OilCheckInput(epochDay = 20_110, odometerKm = 129_000, levelPercent = 90),
            )
            advanceUntilIdle()
            assertEquals(130_000, odometerRepository.latestForVehicle(vehicleId)?.km)
            assertEquals(1, odometerRepository.observeAllForVehicle(vehicleId).first().size)

            // A reading above the current one moves the log, stamped with the
            // check's own day — the timeline shows the combined row.
            viewModel.recordOilCheck(
                vehicleId,
                OilCheckInput(epochDay = 20_142, odometerKm = 134_100, levelPercent = 80),
            )
            advanceUntilIdle()
            assertEquals(134_100, odometerRepository.latestForVehicle(vehicleId)?.km)
            assertEquals(20_142L, odometerRepository.latestForVehicle(vehicleId)?.epochDay)
        }

    @Test
    fun hintDeltas_skipKm_whenEitherCheckHasNoOdometer() =
        runTest(testDispatcher) {
            seedVehicle()
            viewModel.recordOilCheck(vehicleId, OilCheckInput(epochDay = 20_100, odometerKm = null, levelPercent = 90))
            advanceUntilIdle()
            viewModel.recordOilCheck(
                vehicleId,
                OilCheckInput(epochDay = 20_115, odometerKm = 132_000, levelPercent = 85),
            )
            advanceUntilIdle()

            val delta = oilCheckRows(oilRepository.observeOverviewForVehicle(vehicleId).first().checks).first().delta
            assertEquals(-5, delta?.levelPercent)
            assertEquals(15L, delta?.days)
            assertNull(delta?.km)
        }

    private suspend fun TestScope.seedVehicle() {
        vehicleId =
            vehicleRepository.save(
                VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
            )
        selectionStore.setSelectedVehicleId(vehicleId)
        advanceUntilIdle()
    }
}
