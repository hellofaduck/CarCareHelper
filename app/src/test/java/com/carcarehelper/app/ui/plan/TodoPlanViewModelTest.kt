package com.carcarehelper.app.ui.plan

import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.TodoItemParams
import com.carcarehelper.app.data.repository.TodoItemRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.ui.profile.AttachmentSaver
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import java.time.LocalDate
import java.util.concurrent.Executor

/**
 * The Plan tab's personal to-dos ([PlanViewModel]): a new task is stamped with
 * today as its creation day, an edit preserves the original stamp, the
 * checkbox archives with today / restores, delete removes the row, and the UI
 * state splits the car's rows into the active list and the archive.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TodoPlanViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var todoItemRepository: TodoItemRepository
    private lateinit var viewModel: PlanViewModel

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
        todoItemRepository = TodoItemRepository(database.todoItemDao)
        viewModel =
            PlanViewModel(
                PlanDependencies(
                    vehicleRepository = vehicleRepository,
                    selectionStore = FakeVehicleSelectionStore(null),
                    partRepository = PartRepository(database.partDao()),
                    odometerRepository = OdometerRepository(database.odometerDao()),
                    insuranceRepository = InsuranceRepository(database.insuranceDao()),
                    plannedMaintenanceRepository = PlannedMaintenanceRepository(database.plannedMaintenanceDao()),
                    todoItemRepository = todoItemRepository,
                    servicePresetRepository = ServicePresetRepository(database.servicePresetDao()),
                    attachmentRepository = AttachmentRepository(database.attachmentDao()),
                    attachmentSaver = AttachmentSaver { _, _, _ -> null },
                ),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        database.close()
    }

    @Test
    fun saveTodo_createsWithTodaysCreationDay() =
        runTest(testDispatcher) {
            seedVehicle()
            val collector = subscribe()
            advanceUntilIdle()

            // The form (TodoFormState.input) trims; the view model persists
            // what it receives — exactly like savePlan.
            viewModel.saveTodo(
                TodoFormInput(
                    title = "Купить шины",
                    note = "до ноября",
                    dueAtEpochDay = 20_100,
                    remindBeforeMinutes = 1440,
                ),
            )
            advanceUntilIdle()
            collector.cancel()

            val saved = todoItemRepository.observeActiveForVehicle(VEHICLE_ID).first().single()
            assertEquals("Купить шины", saved.title)
            assertEquals("до ноября", saved.note)
            assertEquals(20_100L, saved.dueAtEpochDay)
            assertEquals(1440, saved.remindBeforeMinutes)
            assertEquals(LocalDate.now().toEpochDay(), saved.createdAtEpochDay)
            assertNull(saved.completedAtEpochDay)
        }

    @Test
    fun saveTodo_editPreservesTheOriginalCreationDay() =
        runTest(testDispatcher) {
            seedVehicle()
            val collector = subscribe()
            advanceUntilIdle()
            viewModel.saveTodo(TodoFormInput(title = "Позвонить в сервис"))
            advanceUntilIdle()
            val original = todoItemRepository.observeActiveForVehicle(VEHICLE_ID).first().single()

            viewModel.saveTodo(
                TodoFormInput(id = original.id, title = "Позвонить в сервис завтра"),
            )
            advanceUntilIdle()
            collector.cancel()

            val edited = todoItemRepository.observeActiveForVehicle(VEHICLE_ID).first().single()
            assertEquals(original.id, edited.id)
            assertEquals("Позвонить в сервис завтра", edited.title)
            assertEquals(original.createdAtEpochDay, edited.createdAtEpochDay)
            // The edit touched nothing else — archive state stays untouched.
            assertNull(edited.completedAtEpochDay)
        }

    @Test
    fun setTodoCompleted_archivesWithToday_andUnarchiveRestores() =
        runTest(testDispatcher) {
            seedVehicle()
            val collector = subscribe()
            advanceUntilIdle()
            viewModel.saveTodo(TodoFormInput(title = "Поменять щётки"))
            advanceUntilIdle()
            val todoId =
                todoItemRepository
                    .observeActiveForVehicle(VEHICLE_ID)
                    .first()
                    .single()
                    .id

            viewModel.setTodoCompleted(todoId, done = true)
            advanceUntilIdle()
            collector.cancel()

            val archived = todoItemRepository.observeArchivedForVehicle(VEHICLE_ID).first().single()
            assertEquals(todoId, archived.id)
            assertEquals(LocalDate.now().toEpochDay(), archived.completedAtEpochDay)
            assertTrue(todoItemRepository.observeActiveForVehicle(VEHICLE_ID).first().isEmpty())

            // The archive row's checkbox puts the task back on the active list.
            viewModel.setTodoCompleted(todoId, done = false)
            advanceUntilIdle()

            val restored = todoItemRepository.observeActiveForVehicle(VEHICLE_ID).first().single()
            assertNull(restored.completedAtEpochDay)
            assertTrue(todoItemRepository.observeArchivedForVehicle(VEHICLE_ID).first().isEmpty())
        }

    @Test
    fun deleteTodo_removesTheRow() =
        runTest(testDispatcher) {
            seedVehicle()
            val seeded =
                todoItemRepository.save(
                    TodoItemParams(
                        vehicleId = VEHICLE_ID,
                        title = "Выбросить",
                        createdAtEpochDay = LocalDate.now().toEpochDay(),
                    ),
                )

            viewModel.deleteTodo(seeded)
            advanceUntilIdle()

            assertTrue(todoItemRepository.observeActiveForVehicle(VEHICLE_ID).first().isEmpty())
            assertTrue(todoItemRepository.observeArchivedForVehicle(VEHICLE_ID).first().isEmpty())
        }

    @Test
    fun uiState_splitsActiveTodosFromTheArchive() =
        runTest(testDispatcher) {
            seedVehicle()
            val collector = subscribe()
            advanceUntilIdle()
            val created =
                todoItemRepository.save(
                    TodoItemParams(
                        vehicleId = VEHICLE_ID,
                        title = "Активная",
                        createdAtEpochDay = LocalDate.now().toEpochDay(),
                    ),
                )
            val finished =
                todoItemRepository.save(
                    TodoItemParams(
                        vehicleId = VEHICLE_ID,
                        title = "Архивная",
                        createdAtEpochDay = LocalDate.now().toEpochDay() - 1,
                    ),
                )
            // Archival goes through setCompletedAt: completed yesterday.
            todoItemRepository.setCompletedAt(finished, LocalDate.now().toEpochDay() - 1)
            advanceUntilIdle()
            val state = viewModel.uiState.value
            collector.cancel()

            assertEquals(listOf("Активная"), state.activeTodos.map { it.title })
            assertEquals(listOf(created), state.activeTodos.map { it.id })
            assertEquals(listOf("Архивная"), state.archivedTodos.map { it.title })
            assertEquals(listOf(finished), state.archivedTodos.map { it.id })
        }

    private suspend fun seedVehicle(): Long =
        vehicleRepository.save(
            VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
        )

    /** Keeps [PlanViewModel.uiState] subscribed so its value advances in the test. */
    private fun TestScope.subscribe() = launch(start = CoroutineStart.UNDISPATCHED) { viewModel.uiState.collect {} }

    private companion object {
        const val VEHICLE_ID = 1L
    }
}
