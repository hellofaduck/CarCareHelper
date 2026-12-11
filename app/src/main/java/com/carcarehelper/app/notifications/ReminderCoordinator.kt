package com.carcarehelper.app.notifications

import com.carcarehelper.app.core.suspendRunCatching
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilOverview
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** The reminder-relevant rows of one car; equality is what change detection reads. */
data class VehicleReminderData(
    val parts: List<PartEntity>,
    val insurances: List<InsuranceEntity>,
    val plans: List<PlannedMaintenanceEntity>,
    val odometerEntries: List<OdometerEntryEntity>,
    val oil: OilOverview,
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
)

/**
 * The missing link between the data layer and the reminder schedule: observes
 * EVERY flow the reminder evaluation reads (vehicles, active parts,
 * insurances, open plans, the odometer log, oil checks with their reminder
 * config) and re-schedules the reminder check whenever any of them changes.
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

    private fun vehicleChanges(vehicleId: Long): Flow<VehicleReminderData> =
        combine(
            deps.partRepository.observeActiveForVehicle(vehicleId),
            deps.insuranceRepository.observeForVehicle(vehicleId),
            deps.plannedMaintenanceRepository.observeOpenForVehicle(vehicleId),
            deps.odometerRepository.observeAllForVehicle(vehicleId),
            deps.oilRepository.observeOverviewForVehicle(vehicleId),
        ) { parts, insurances, plans, odometerEntries, oil ->
            VehicleReminderData(parts, insurances, plans, odometerEntries, oil)
        }
}
