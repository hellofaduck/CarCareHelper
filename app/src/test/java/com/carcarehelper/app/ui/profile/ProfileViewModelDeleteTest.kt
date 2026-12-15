package com.carcarehelper.app.ui.profile

import android.net.Uri
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import com.carcarehelper.app.data.repository.AttachmentParams
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceParams
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilCheckParams
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceParams
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.notifications.CalendarEventCleanup
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
 * [ProfileViewModel.deleteVehicle] on its own, without Compose: the whole car
 * goes — rows by cascade, attachment files hand in hand with their rows,
 * including the ones the cascaded insurances owned — and the selection of the
 * deleted car clears. The database runs on direct executors so DAO calls
 * complete inline and [advanceUntilIdle] drains the launched coroutines
 * deterministically.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProfileViewModelDeleteTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var attachmentRepository: AttachmentRepository
    private lateinit var insuranceRepository: InsuranceRepository
    private lateinit var oilRepository: OilRepository
    private lateinit var selectionStore: FakeVehicleSelectionStore
    private lateinit var viewModel: ProfileViewModel

    private val removedFiles = mutableListOf<String>()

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
        attachmentRepository = AttachmentRepository(database.attachmentDao())
        insuranceRepository = InsuranceRepository(database.insuranceDao())
        oilRepository = OilRepository(database.oilCheckDao, database.oilReminderDao)
        selectionStore = FakeVehicleSelectionStore(null)
        viewModel =
            ProfileViewModel(
                ProfileDependencies(
                    vehicleRepository = vehicleRepository,
                    selectionStore = selectionStore,
                    odometerRepository = OdometerRepository(database.odometerDao()),
                    operationRepository = OperationRepository(database.operationDao()),
                    oilRepository = oilRepository,
                    insuranceRepository = insuranceRepository,
                    plannedMaintenanceRepository =
                        PlannedMaintenanceRepository(database.plannedMaintenanceDao()),
                    partRepository = PartRepository(database.partDao()),
                    calendarEventCleanup =
                        CalendarEventCleanup { keyPrefix -> cleanedPrefixes.add(keyPrefix) },
                    attachments =
                        VehicleAttachments(
                            repository = attachmentRepository,
                            saver = AttachmentSaver { _: Uri, _: String, _: String? -> null },
                            fileRemover = { fileName ->
                                removedFiles += fileName
                                true
                            },
                        ),
                ),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        database.close()
    }

    @Test
    fun deleteVehicle_dropsTheCar_itsHistory_andItsAttachmentFiles() =
        runTest(testDispatcher) {
            val keepId =
                vehicleRepository.save(
                    VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
                )
            val doomedId =
                vehicleRepository.save(
                    VehicleParams(name = "Winter", make = "Mazda", model = "MX-5", createdAtEpochDay = 20_000),
                )
            database.operationDao().upsert(
                com.carcarehelper.app.data.db.entity.OperationEntity(
                    vehicleId = doomedId,
                    epochDay = 20_100,
                    category = com.carcarehelper.app.data.db.entity.OperationCategory.MAINTENANCE,
                    title = "Oil change",
                ),
            )
            attachmentRepository.add(
                AttachmentParams(
                    AttachmentOwnerType.STS_FRONT,
                    doomedId,
                    "attachments/doc-sts-front-1.jpg",
                    "image/jpeg",
                    20_000,
                ),
            )
            attachmentRepository.add(
                AttachmentParams(
                    AttachmentOwnerType.VEHICLE,
                    doomedId,
                    "attachments/vehicle-1.pdf",
                    "application/pdf",
                    20_000,
                ),
            )
            // The policy row itself cascades with the car, so its attachment
            // rows AND files need the explicit sweep under test.
            val insuranceId =
                insuranceRepository.save(
                    InsuranceParams(
                        vehicleId = doomedId,
                        typeName = "OSAGO",
                        endEpochDay = 21_000,
                    ),
                )
            attachmentRepository.add(
                AttachmentParams(
                    AttachmentOwnerType.INSURANCE,
                    insuranceId,
                    "attachments/insurance-osago-1.jpg",
                    "image/jpeg",
                    20_000,
                ),
            )
            // The doomed car's oil history and reminder config cascade with it.
            oilRepository.setReminderInterval(doomedId, 14)
            oilRepository.recordCheck(
                OilCheckParams(vehicleId = doomedId, epochDay = 20_100, odometerKm = 130_000, levelPercent = 90),
            )
            // Plans and parts cascade with the car too — their reminder events
            // must be swept, and the keeper car's must stay untouched.
            val doomedPlanId =
                PlannedMaintenanceRepository(database.plannedMaintenanceDao())
                    .save(
                        PlannedMaintenanceParams(vehicleId = doomedId, title = "Timing belt", dueEpochDay = 20_200),
                    )
            val keepPlanId =
                PlannedMaintenanceRepository(database.plannedMaintenanceDao())
                    .save(
                        PlannedMaintenanceParams(vehicleId = keepId, title = "Brake check", dueEpochDay = 20_200),
                    )
            val keepPartId =
                PartRepository(database.partDao())
                    .save(
                        PartParams(
                            vehicleId = keepId,
                            name = "Wipers",
                            installedEpochDay = 20_000,
                            intervalKm = 10_000,
                        ),
                    )
            val doomedPartId =
                PartRepository(database.partDao())
                    .save(
                        PartParams(
                            vehicleId = doomedId,
                            name = "Belts",
                            installedEpochDay = 20_000,
                            intervalKm = 10_000,
                        ),
                    )
            selectionStore.setSelectedVehicleId(doomedId)
            val doomed = vehicleRepository.getById(doomedId) ?: error("missing")

            viewModel.deleteVehicle(doomed)
            advanceUntilIdle()

            assertNull(vehicleRepository.getById(doomedId))
            assertEquals("Daily", vehicleRepository.getById(keepId)?.name)
            assertTrue(database.operationDao().getAll().isEmpty())
            assertTrue(attachmentRepository.getAll().isEmpty())
            assertTrue(oilRepository.getAllChecks().isEmpty())
            assertTrue(oilRepository.getAllReminders().isEmpty())
            assertEquals(
                listOf(
                    "attachments/doc-sts-front-1.jpg",
                    "attachments/vehicle-1.pdf",
                    "attachments/insurance-osago-1.jpg",
                ),
                removedFiles,
            )
            assertEquals(null, selectionStore.selection.value)
            // Every reminder-key prefix of the doomed car was swept — its own
            // oil reminder plus the doomed plan/policy/… rows — and nothing
            // belonging to the keeper car.
            assertEquals(
                setOf(
                    "insurance:$insuranceId:",
                    "plan:$doomedPlanId:",
                    "part:$doomedPartId:",
                    "oil:$doomedId:",
                ),
                cleanedPrefixes.toSet(),
            )
            assertTrue("plan:$keepPlanId:" !in cleanedPrefixes)
            assertTrue("part:$keepPartId:" !in cleanedPrefixes)
        }

    @Test
    fun deleteVehicle_keepsTheSelectionOfAnotherCar() =
        runTest(testDispatcher) {
            val keepId =
                vehicleRepository.save(
                    VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
                )
            val doomedId =
                vehicleRepository.save(
                    VehicleParams(name = "Winter", make = "Mazda", model = "MX-5", createdAtEpochDay = 20_000),
                )
            selectionStore.setSelectedVehicleId(keepId)

            viewModel.deleteVehicle(vehicleRepository.getById(doomedId) ?: error("missing"))
            advanceUntilIdle()

            assertEquals(keepId, selectionStore.selection.value)
        }
}
