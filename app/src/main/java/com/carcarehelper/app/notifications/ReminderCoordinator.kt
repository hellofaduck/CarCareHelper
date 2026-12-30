package com.carcarehelper.app.notifications

import com.carcarehelper.app.core.suspendRunCatching
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.TodoItemEntity
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilOverview
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.TodoItemRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/** The reminder-relevant rows of one car; equality is what change detection reads. */
data class VehicleReminderData(
    val parts: List<PartEntity>,
    val insurances: List<InsuranceEntity>,
    val plans: List<PlannedMaintenanceEntity>,
    val odometerEntries: List<OdometerEntryEntity>,
    val oil: OilOverview,
    /** The car's personal to-dos still on the checklist (issue #39). */
    val todos: List<TodoItemEntity> = emptyList(),
)

/** The reminder-relevant rows of the whole garage. */
data class ReminderDataSnapshot(
    val vehicles: List<VehicleReminderData>,
)

/** The repositories whose changes re-arm the reminder check; bundled like every other deps set. */
data class ReminderCoordinatorDeps(
    val vehicleRepository: VehicleRepository,
    val partRepository: PartRepository,
    val insuranceRepository: InsuranceRepository,
    val plannedMaintenanceRepository: PlannedMaintenanceRepository,
    val odometerRepository: OdometerRepository,
    val oilRepository: OilRepository,
    val todoItemRepository: TodoItemRepository,
)

/**
 * The missing link between the data layer and the reminder schedule: observes
 * EVERY flow the reminder evaluation reads (vehicles, active parts,
 * insurances, open plans, personal to-dos, the odometer log, oil checks with
 * their reminder config) and re-schedules the reminder check whenever any of
 * them changes.
 *
 * Without it the check ran only on its ~12 h periodic cadence, so a record
 * saved (or imported) past its term stayed silent until the next tick — the
 * screen relabelled the item as due while nothing was ever posted. With it,
 * statuses and notifications recalculate interactively in BOTH directions:
 * an item that becomes due notifies right away, and one a data edit moved out
 * of the due state gets its stale notification swept by the same check.
 *
 * The scheduling hook is injected (the WorkManager call in production) so the
 * observation logic tests against a plain recording lambda. Collector safety:
 * the collect runs inside [suspendRunCatching] — an unexpected failure (a
 * database closed mid-restore) stops the collector without crashing the app
 * scope, while a cancelled scope rethrows its [kotlinx.coroutines.CancellationException]
 * and stays cancelled.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReminderCoordinator(
    private val deps: ReminderCoordinatorDeps,
    private val scope: CoroutineScope,
    private val scheduleCheck: () -> Unit,
    /**
     * The precision wake-up for a to-do's reminder moment ([todoId], millis
     * from now — see [scheduleTodoWakes]); injected like [scheduleCheck] so
     * the logic tests against plain recording lambdas (no Android types).
     */
    private val scheduleTodoWake: (todoId: Long, delayMillis: Long) -> Unit = { _, _ -> },
    /** Cancels a to-do's pending wake; the no-op default keeps tests light. */
    private val cancelTodoWake: (todoId: Long) -> Unit = {},
) {
    /** Starts observing for the lifetime of [scope]; safe to call once at app start. */
    fun start() {
        scope.launch {
            suspendRunCatching {
                dataChanges().collect {
                    scheduleCheck()
                }
            }
        }
        scope.launch {
            suspendRunCatching {
                todoWakes().collect { snapshot ->
                    scheduleTodoWakes(snapshot)
                }
            }
        }
    }

    /**
     * Emits a snapshot whenever any reminder-relevant row changes (Room's
     * invalidation tracker drives the underlying flows), deduplicated so an
     * unrelated write that changes nothing reminder-wise does not re-enqueue.
     */
    internal fun dataChanges(): Flow<ReminderDataSnapshot> =
        deps.vehicleRepository
            .observeAll()
            .flatMapLatest { vehicles ->
                if (vehicles.isEmpty()) {
                    flowOf(ReminderDataSnapshot(vehicles = emptyList()))
                } else {
                    combine(vehicles.map { vehicle -> vehicleChanges(vehicle.id) }) { perVehicle ->
                        ReminderDataSnapshot(perVehicle.toList())
                    }
                }
            }.distinctUntilChanged()

    /**
     * The same snapshots the change detection sees — a second collector turns
     * them into the per-to-do precision wakes: the periodic check runs only
     * every ~12 h, so "remind 12 hours before" would otherwise drift up to a
     * half-day. Every emission re-arms the whole fleet: a future reminder
     * moment schedules its wake, anything without one (no due date, no lead,
     * or already due) cancels it — completing or deleting a row drops its
     * wake together with the row.
     */
    internal fun todoWakes(): Flow<ReminderDataSnapshot> = dataChanges()

    private fun scheduleTodoWakes(snapshot: ReminderDataSnapshot) {
        val nowMillis = System.currentTimeMillis()
        for (vehicle in snapshot.vehicles) {
            for (todo in vehicle.todos) {
                val delayMillis = todoWakeDelayMillis(todo, nowMillis)
                if (delayMillis != null && delayMillis > 0) {
                    scheduleTodoWake(todo.id, delayMillis)
                } else {
                    cancelTodoWake(todo.id)
                }
            }
        }
    }

    /**
     * Millis from [nowMillis] until the to-do's reminder moment — the due
     * day's LOCAL midnight minus the lead — or null when either dimension is
     * untracked (no due date, no lead: nothing to wake up for).
     */
    private fun todoWakeDelayMillis(
        todo: TodoItemEntity,
        nowMillis: Long,
    ): Long? {
        val dueAtEpochDay = todo.dueAtEpochDay
        val remindBeforeMinutes = todo.remindBeforeMinutes
        if (dueAtEpochDay == null || remindBeforeMinutes == null) return null
        val triggerMillis =
            LocalDate
                .ofEpochDay(dueAtEpochDay)
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli() - remindBeforeMinutes * MILLIS_PER_MINUTE
        return triggerMillis - nowMillis
    }

    private fun vehicleChanges(vehicleId: Long): Flow<VehicleReminderData> =
        combine(
            combine(
                deps.todoItemRepository.observeActiveForVehicle(vehicleId),
                deps.odometerRepository.observeAllForVehicle(vehicleId),
                deps.oilRepository.observeOverviewForVehicle(vehicleId),
            ) { todos, odometerEntries, oil -> Triple(todos, odometerEntries, oil) },
            deps.partRepository.observeActiveForVehicle(vehicleId),
            deps.insuranceRepository.observeForVehicle(vehicleId),
            deps.plannedMaintenanceRepository.observeOpenForVehicle(vehicleId),
        ) { (todos, odometerEntries, oil), parts, insurances, plans ->
            VehicleReminderData(
                parts = parts,
                insurances = insurances,
                plans = plans,
                odometerEntries = odometerEntries,
                oil = oil,
                todos = todos,
            )
        }

    private companion object {
        const val MILLIS_PER_MINUTE = 60_000L
    }
}
