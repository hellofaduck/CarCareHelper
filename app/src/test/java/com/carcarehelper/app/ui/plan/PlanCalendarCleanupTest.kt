package com.carcarehelper.app.ui.plan

import android.net.Uri
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceParams
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceParams
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.TodoItemRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.notifications.CalendarEventCleanup
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.ui.profile.AttachmentFileRemover
import com.carcarehelper.app.ui.profile.AttachmentSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * The calendar-event cleanup wiring of [PlanViewModel]'s PERMANENT deletions
 * (issue #30): deleting a plan cleans «plan:<id>:», deleting a policy cleans
 * «insurance:<id>:» — while cancel/finish (the row SURVIVES) never touch the
 * calendar. The fake records the prefixes, so the test verifies the exact
 * cleanup contract without touching the real Calendar Provider.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanCalendarCleanupTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var plannedMaintenanceRepository: PlannedMaintenanceRepository
    private lateinit var insuranceRepository: InsuranceRepository
    private lateinit var viewModel: PlanViewModel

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
        plannedMaintenanceRepository = PlannedMaintenanceRepository(database.plannedMaintenanceDao())
        insuranceRepository = InsuranceRepository(database.insuranceDao())
        viewModel =
            PlanViewModel(
                PlanDependencies(
                    vehicleRepository = vehicleRepository,
                    selectionStore = FakeVehicleSelectionStore(null),
                    partRepository = PartRepository(database.partDao()),
                    odometerRepository = OdometerRepository(database.odometerDao()),
                    insuranceRepository = insuranceRepository,
                    plannedMaintenanceRepository = plannedMaintenanceRepository,
                    todoItemRepository = TodoItemRepository(database.todoItemDao),
                    servicePresetRepository = ServicePresetRepository(database.servicePresetDao()),
                    attachmentRepository = AttachmentRepository(database.attachmentDao()),
                    attachmentSaver = AttachmentSaver { _: Uri, _: String, _: String? -> null },
                    attachmentFileRemover = AttachmentFileRemover { true },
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
    fun deletePlan_cleansItsCalendarEvents_rowGoesToo() =
        runTest(testDispatcher) {
            val vehicleId =
                vehicleRepository.save(
                    VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
                )
            val planId =
                plannedMaintenanceRepository.save(
                    PlannedMaintenanceParams(
                        vehicleId = vehicleId,
                        title = "Replace brake fluid",
                        dueEpochDay = 21_000,
                        dueKm = null,
                        status = PlannedMaintenanceStatus.PLANNED,
                    ),
                )

            viewModel.deletePlan(planId)
            advanceUntilIdle()

            assertEquals(listOf("plan:$planId:"), cleanedPrefixes)
            assertFalse(plannedMaintenanceRepository.getAll().any { it.id == planId })
        }

    @Test
    fun deleteInsurance_cleansItsCalendarEvents() =
        runTest(testDispatcher) {
            val vehicleId =
                vehicleRepository.save(
                    VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
                )
            val insuranceId =
                insuranceRepository.save(
                    InsuranceParams(
                        vehicleId = vehicleId,
                        typeName = "OSAGO",
                        endEpochDay = 21_000,
                    ),
                )

            viewModel.deleteInsurance(insuranceId)
            advanceUntilIdle()

            assertEquals(listOf("insurance:$insuranceId:"), cleanedPrefixes)
            assertNull(insuranceRepository.getById(insuranceId))
        }

    @Test
    fun cancelAndFinish_keepTheRow_andNeverTouchTheCalendar() =
        runTest(testDispatcher) {
            val vehicleId =
                vehicleRepository.save(
                    VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
                )
            val planId =
                plannedMaintenanceRepository.save(
                    PlannedMaintenanceParams(
                        vehicleId = vehicleId,
                        title = "Replace brake fluid",
                        dueEpochDay = 21_000,
                        dueKm = null,
                        status = PlannedMaintenanceStatus.PLANNED,
                    ),
                )

            viewModel.cancelPlan(planId)
            advanceUntilIdle()
            viewModel.finishPlan(planId, replan = false)
            advanceUntilIdle()

            assertTrue(cleanedPrefixes.isEmpty())
        }
}
