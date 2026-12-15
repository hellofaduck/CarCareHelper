package com.carcarehelper.app.ui.services

import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.ServicePresetParams
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.ui.plan.PresetFormInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

/**
 * [ServicesViewModel]'s work history: the open service pulls the timeline
 * operations whose place matches its name — across ALL vehicles — sorted
 * newest first; closing returns to the plain list. Save/delete go through the
 * same repository row the Plan tab edits.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ServicesViewModelHistoryTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var servicePresetRepository: ServicePresetRepository
    private lateinit var operationRepository: OperationRepository
    private lateinit var viewModel: ServicesViewModel
    private var vehicleAId = 0L
    private var vehicleBId = 0L
    private var presetId = 0L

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
        servicePresetRepository = ServicePresetRepository(database.servicePresetDao())
        operationRepository = OperationRepository(database.operationDao())
        viewModel =
            ServicesViewModel(
                servicePresetRepository = servicePresetRepository,
                operationRepository = operationRepository,
            )
        runBlocking {
            vehicleAId =
                vehicleRepository.save(
                    VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
                )
            vehicleBId =
                vehicleRepository.save(
                    VehicleParams(name = "Second", make = "Lada", model = "Granta", createdAtEpochDay = 20_000),
                )
            presetId =
                servicePresetRepository.save(
                    ServicePresetParams(name = "Автосервис на Садовой", address = "ул. Садовая, 1"),
                )
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        database.close()
    }

    /**
     * Keeps a subscriber on the WhileSubscribed state for the whole test:
     * without it the upstream never runs and `.value` stays the initial one.
     */
    private fun TestScope.keepUiStateHot() {
        backgroundScope.launch(UnconfinedTestDispatcher(testDispatcher.scheduler)) {
            viewModel.uiState.collect { }
        }
    }

    @Test
    fun openHistory_listsMatchingOperationsAcrossVehicles_newestFirst() =
        runTest(testDispatcher) {
            keepUiStateHot()
            saveOperation(
                vehicleId = vehicleAId,
                title = "Замена масла",
                place = "Автосервис на Садовой",
                epochDay = 20_100,
                km = 120_000,
            )
            saveOperation(
                vehicleId = vehicleBId,
                title = "Замена колодок",
                place = "автосервис на садовой",
                epochDay = 20_050,
                km = 118_000,
            )
            saveOperation(
                vehicleId = vehicleAId,
                title = "Другой сервис",
                place = "Гараж на Садовой",
                epochDay = 20_060,
                km = 119_000,
            )
            saveOperation(vehicleId = vehicleAId, title = "Без места", place = null, epochDay = 20_040, km = 117_000)

            viewModel.openHistory(presetId)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals("Автосервис на Садовой", state.historyService?.name)
            assertEquals(
                listOf(
                    ServiceWork(epochDay = 20_100, title = "Замена масла", odometerKm = 120_000),
                    ServiceWork(epochDay = 20_050, title = "Замена колодок", odometerKm = 118_000),
                ),
                state.history,
            )
        }

    @Test
    fun closeHistory_clearsTheOpenService_andItsWorks() =
        runTest(testDispatcher) {
            keepUiStateHot()
            saveOperation(
                vehicleId = vehicleAId,
                title = "Замена масла",
                place = "Автосервис на Садовой",
                epochDay = 20_100,
                km = 120_000,
            )
            viewModel.openHistory(presetId)
            advanceUntilIdle()

            viewModel.closeHistory()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertNull(state.historyService)
            assertEquals(emptyList<ServiceWork>(), state.history)
        }

    @Test
    fun deletingAService_keepsTheOperationsThatNamedIt() =
        runTest(testDispatcher) {
            keepUiStateHot()
            saveOperation(
                vehicleId = vehicleAId,
                title = "Замена масла",
                place = "Автосервис на Садовой",
                epochDay = 20_100,
                km = 120_000,
            )

            viewModel.deleteService(presetId)
            advanceUntilIdle()

            // The preset row is gone; the operations keep their free-text place.
            assertEquals(
                emptyList<String>(),
                viewModel.uiState.value.services
                    .map { it.name },
            )
            assertEquals(1, operationRepository.getAll().size)
        }

    @Test
    fun saveService_persistsTheFormInput_includingTheMapsLink() =
        runTest(testDispatcher) {
            viewModel.saveService(
                PresetFormInput(
                    name = "Шиномонтаж напротив",
                    contact = "+7 900 000-00-00",
                    mapsUrl = "https://yandex.ru/maps/?pt=30.3,59.9",
                ),
            )
            advanceUntilIdle()

            val saved = servicePresetRepository.getAll().first { it.name == "Шиномонтаж напротив" }
            assertEquals("+7 900 000-00-00", saved.contact)
            assertEquals("https://yandex.ru/maps/?pt=30.3,59.9", saved.mapsUrl)
        }

    private suspend fun saveOperation(
        vehicleId: Long,
        title: String,
        place: String?,
        epochDay: Long,
        km: Int,
    ) {
        operationRepository.save(
            OperationParams(
                vehicleId = vehicleId,
                epochDay = epochDay,
                odometerKm = km,
                category = OperationCategory.MAINTENANCE,
                title = title,
                place = place,
            ),
        )
    }
}
