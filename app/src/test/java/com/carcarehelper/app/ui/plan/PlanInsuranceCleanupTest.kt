package com.carcarehelper.app.ui.plan

import android.net.Uri
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import com.carcarehelper.app.data.repository.AttachmentParams
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceParams
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.TodoItemRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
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
import org.junit.Assert.assertNotNull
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
 * [PlanViewModel.deleteInsurance]: the policy row goes together with its
 * attachment rows AND the files behind them — nothing is left orphaned in
 * app-private storage, and other policies keep their attachments. The database
 * runs on direct executors so DAO calls complete inline and [advanceUntilIdle]
 * drains the launched coroutines deterministically.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanInsuranceCleanupTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var insuranceRepository: InsuranceRepository
    private lateinit var attachmentRepository: AttachmentRepository
    private lateinit var viewModel: PlanViewModel

    private val removedFiles = mutableListOf<String>()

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
        insuranceRepository = InsuranceRepository(database.insuranceDao())
        attachmentRepository = AttachmentRepository(database.attachmentDao())
        viewModel =
            PlanViewModel(
                PlanDependencies(
                    vehicleRepository = vehicleRepository,
                    selectionStore = FakeVehicleSelectionStore(null),
                    partRepository = PartRepository(database.partDao()),
                    odometerRepository = OdometerRepository(database.odometerDao()),
                    insuranceRepository = insuranceRepository,
                    plannedMaintenanceRepository = PlannedMaintenanceRepository(database.plannedMaintenanceDao()),
                    todoItemRepository = TodoItemRepository(database.todoItemDao),
                    servicePresetRepository = ServicePresetRepository(database.servicePresetDao()),
                    attachmentRepository = attachmentRepository,
                    attachmentSaver = AttachmentSaver { _: Uri, _: String, _: String? -> null },
                    attachmentFileRemover =
                        AttachmentFileRemover { fileName ->
                            removedFiles += fileName
                            true
                        },
                ),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        database.close()
    }

    @Test
    fun deleteInsurance_dropsThePolicy_itsAttachmentRows_andTheirFiles() =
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
            attachmentRepository.add(
                AttachmentParams(
                    AttachmentOwnerType.INSURANCE,
                    insuranceId,
                    "attachments/insurance-1.jpg",
                    "image/jpeg",
                    20_000,
                ),
            )
            attachmentRepository.add(
                AttachmentParams(
                    AttachmentOwnerType.INSURANCE,
                    insuranceId,
                    "attachments/insurance-2.pdf",
                    "application/pdf",
                    20_000,
                ),
            )

            viewModel.deleteInsurance(insuranceId)
            advanceUntilIdle()

            assertNull(insuranceRepository.getById(insuranceId))
            assertTrue(attachmentRepository.getAll().isEmpty())
            assertEquals(
                listOf("attachments/insurance-1.jpg", "attachments/insurance-2.pdf"),
                removedFiles,
            )
        }

    @Test
    fun deleteInsurance_keepsOtherPoliciesAttachments() =
        runTest(testDispatcher) {
            val vehicleId =
                vehicleRepository.save(
                    VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
                )
            val doomedId =
                insuranceRepository.save(
                    InsuranceParams(
                        vehicleId = vehicleId,
                        typeName = "OSAGO",
                        endEpochDay = 21_000,
                    ),
                )
            val keepId =
                insuranceRepository.save(
                    InsuranceParams(
                        vehicleId = vehicleId,
                        typeName = "KASKO",
                        endEpochDay = 21_100,
                    ),
                )
            attachmentRepository.add(
                AttachmentParams(
                    AttachmentOwnerType.INSURANCE,
                    doomedId,
                    "attachments/insurance-doomed.jpg",
                    "image/jpeg",
                    20_000,
                ),
            )
            attachmentRepository.add(
                AttachmentParams(
                    AttachmentOwnerType.INSURANCE,
                    keepId,
                    "attachments/insurance-kept.jpg",
                    "image/jpeg",
                    20_000,
                ),
            )

            viewModel.deleteInsurance(doomedId)
            advanceUntilIdle()

            assertNull(insuranceRepository.getById(doomedId))
            assertNotNull(insuranceRepository.getById(keepId))
            assertEquals(listOf("attachments/insurance-kept.jpg"), attachmentRepository.getAll().map { it.fileName })
            assertEquals(listOf("attachments/insurance-doomed.jpg"), removedFiles)
        }
}
