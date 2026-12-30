package com.carcarehelper.app.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.carcarehelper.app.CarCareApp
import com.carcarehelper.app.R
import com.carcarehelper.app.core.reminders.InsuranceReminderInput
import com.carcarehelper.app.core.reminders.OilReminderInput
import com.carcarehelper.app.core.reminders.PartReminderInput
import com.carcarehelper.app.core.reminders.PlannedMaintenanceInput
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.core.reminders.ReminderEngine
import com.carcarehelper.app.core.reminders.TodoReminderInput
import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.InsuranceTypeNames
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.TodoItemRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import kotlinx.coroutines.flow.first
import java.time.LocalDate

/** Collaborators the worker needs, grouped so tests can inject doubles. */
data class ReminderWorkerDeps(
    val vehicleRepository: VehicleRepository,
    val partRepository: PartRepository,
    val insuranceRepository: InsuranceRepository,
    val odometerRepository: OdometerRepository,
    val oilRepository: OilRepository,
    val plannedMaintenanceRepository: PlannedMaintenanceRepository,
    val todoItemRepository: TodoItemRepository,
    val shownStore: ShownReminderStore,
    /** The user's «убрать» / «отложить» decisions, made on the Plan tab. */
    val decisionStore: ReminderDecisionStore = NoReminderDecisions,
    val notifier: ReminderNotifier,
) {
    companion object {
        fun fromApplication(context: Context): ReminderWorkerDeps {
            val appContext = context.applicationContext
            val container = (appContext as CarCareApp).container
            return ReminderWorkerDeps(
                vehicleRepository = container.vehicleRepository,
                partRepository = container.partRepository,
                insuranceRepository = container.insuranceRepository,
                odometerRepository = container.odometerRepository,
                oilRepository = container.oilRepository,
                plannedMaintenanceRepository = container.plannedMaintenanceRepository,
                todoItemRepository = container.todoItemRepository,
                shownStore = SharedPrefsShownReminderStore(appContext),
                decisionStore = SharedPrefsReminderDecisionStore(appContext),
                notifier = ReminderNotifier,
            )
        }
    }
}

/**
 * Reminder check for every car in the garage: loads each vehicle's active
 * parts, insurances, open plans, personal to-dos, oil check cadence and
 * latest odometer reading, evaluates them via [ReminderEngine], posts
 * notifications for reminders not shown before, sweeps notifications whose
 * item stopped being due, and nudges the user when an odometer log has gone
 * stale. Every reminder carries its car's name, so a notification always says
 * which car it is about. Also used as the one-off check scheduled after a
 * snooze, a permission grant or a data change ([ReminderCoordinator]).
 */
open class ReminderCheckWorker(
    context: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(context, workerParams) {
    /** Production deps come from [CarCareApp]'s container; tests override. */
    protected open fun createDeps(): ReminderWorkerDeps = ReminderWorkerDeps.fromApplication(applicationContext)

    override suspend fun doWork(): Result {
        val deps = createDeps()
        val appContext = applicationContext
        // Nothing to remind about before onboarding created the first car.
        val vehicles = deps.vehicleRepository.observeAll().first()
        if (vehicles.isEmpty()) return Result.success()

        val today = LocalDate.now()
        val activeKeys = mutableSetOf<String>()
        val canPost = NotificationPermissions.hasNotificationPermission(appContext)
        for (vehicle in vehicles) {
            val reminders = evaluateReminders(deps, appContext, vehicle, today)
            activeKeys += reminders.map { it.key }.toSet()
            if (canPost) {
                postNewReminders(deps, appContext, reminders, today)
            }
        }
        cancelStaleNotifications(deps, appContext, activeKeys)
        checkOdometerNudge(deps, vehicles, today)
        return Result.success()
    }

    /**
     * Posts the reminders that BECAME due since the last check (dedup keys
     * carry the basis, so each new due cycle of a subject is a fresh key).
     * When POST_NOTIFICATIONS is missing nothing is posted and nothing gets
     * marked shown, so reminders resurface once the permission is granted.
     */
    private suspend fun postNewReminders(
        deps: ReminderWorkerDeps,
        appContext: Context,
        reminders: List<Reminder>,
        today: LocalDate,
    ) {
        // A subject the user dismissed or snoozed on the Plan tab stays quiet
        // here too, whatever level its reminder has reached by now.
        val decisions = deps.decisionStore.all()
        reminders
            .filterNot { reminder -> decisions[reminder.subjectKey]?.silences(reminder.basis, today) == true }
            .filterNot { reminder -> deps.shownStore.isShown(reminder.shownKey) }
            .forEach { reminder ->
                if (deps.notifier.postReminder(appContext, reminder)) {
                    deps.shownStore.markShown(reminder.shownKey)
                }
            }
    }

    /**
     * The due reminders of [vehicle], named after its car — the input of both
     * the posting path and the sweep's active-key baseline.
     */
    private suspend fun evaluateReminders(
        deps: ReminderWorkerDeps,
        appContext: Context,
        vehicle: VehicleEntity,
        today: LocalDate,
    ): List<Reminder> {
        val parts = deps.partRepository.observeActiveForVehicle(vehicle.id).first()
        val insurances = deps.insuranceRepository.observeForVehicle(vehicle.id).first()
        val plans = deps.plannedMaintenanceRepository.observeOpenForVehicle(vehicle.id).first()
        val todos = deps.todoItemRepository.observeActiveForVehicle(vehicle.id).first()
        val latestOdometer = deps.odometerRepository.latestForVehicle(vehicle.id)
        // Oil: the reminder needs a config row AND a recorded check to count
        // from — a car without either stays silent. The km dimension rides on
        // the same check: its odometer is where the km interval starts from,
        // and a check without an odometer simply leaves that dimension off.
        val oilReminderConfig = deps.oilRepository.reminderForVehicle(vehicle.id)
        val lastOilCheck = deps.oilRepository.latestCheckForVehicle(vehicle.id)
        val oilInput =
            if (oilReminderConfig != null && lastOilCheck != null) {
                OilReminderInput(
                    vehicleId = vehicle.id,
                    label = appContext.getString(R.string.notifications_oil_check),
                    lastCheckEpochDay = lastOilCheck.epochDay,
                    intervalDays = oilReminderConfig.intervalDays,
                    lastCheckKm = lastOilCheck.odometerKm,
                    intervalKm = oilReminderConfig.intervalKm,
                )
            } else {
                null
            }
        return ReminderEngine
            .evaluate(
                parts =
                    parts.map { part ->
                        PartReminderInput(
                            partId = part.id,
                            name = part.name,
                            installedEpochDay = part.installedEpochDay,
                            installedKm = part.installedKm,
                            intervalKm = part.intervalKm,
                            intervalMonths = part.intervalMonths,
                        )
                    },
                insurances =
                    insurances.map { insurance ->
                        InsuranceReminderInput(
                            insuranceId = insurance.id,
                            label = insuranceLabel(appContext, insurance),
                            endEpochDay = insurance.endEpochDay,
                        )
                    },
                today = today.toKdx(),
                currentKm = latestOdometer?.km ?: 0,
                oil = listOfNotNull(oilInput),
                plans =
                    plans.map { plan ->
                        PlannedMaintenanceInput(
                            planId = plan.id,
                            title = plan.title,
                            dueEpochDay = plan.dueEpochDay,
                            dueKm = plan.dueKm,
                        )
                    },
                // A to-do reminds only when it has BOTH a due date and a lead:
                // rows without either dimension stay quiet, like untracked parts.
                todos =
                    todos.mapNotNull { todo ->
                        val dueAtEpochDay = todo.dueAtEpochDay
                        val remindBeforeMinutes = todo.remindBeforeMinutes
                        if (dueAtEpochDay == null || remindBeforeMinutes == null) {
                            null
                        } else {
                            TodoReminderInput(
                                todoId = todo.id,
                                title = todo.title,
                                dueAtEpochDay = dueAtEpochDay,
                                remindBeforeMinutes = remindBeforeMinutes,
                            )
                        }
                    },
                nowEpochMillis = System.currentTimeMillis(),
            ).map { it.copy(vehicleName = vehicle.displayName) }
    }

    /**
     * Both directions of a data edit: this is the "no longer due" one. Every
     * shown key whose reminder is NOT due anymore (a fresh oil check was
     * recorded, the policy was renewed, the plan was completed, the part was
     * replaced, or the row is gone entirely) gets its notification cancelled
     * and its shown entry cleared — so the same item, moved back into a due
     * state later, notifies again. Escalation leftovers (the «soon»
     * notification a «now overdue» one superseded) are cleaned the same way.
     */
    private suspend fun cancelStaleNotifications(
        deps: ReminderWorkerDeps,
        appContext: Context,
        activeKeys: Set<String>,
    ) {
        for (shown in deps.shownStore.shownKeys()) {
            val baseKey = Reminder.baseKeyOf(shown)
            if (baseKey in activeKeys) continue
            deps.notifier.cancel(appContext, baseKey.hashCode())
            deps.shownStore.clear(shown)
        }
    }

    /**
     * One nudge for the cars whose last reading is stale. The snooze gate is
     * shared: snoozing once silences the nudge for the whole garage.
     */
    private suspend fun checkOdometerNudge(
        deps: ReminderWorkerDeps,
        vehicles: List<VehicleEntity>,
        today: LocalDate,
    ) {
        val snoozed = System.currentTimeMillis() < deps.shownStore.odometerNudgeNextCheckEpochMs()
        if (snoozed) return

        val staleVehicles = mutableListOf<Pair<String, Int>>()
        for (vehicle in vehicles) {
            // A car that never had a reading is not "stale" — stay quiet.
            val lastEntry = deps.odometerRepository.latestForVehicle(vehicle.id) ?: continue
            val daysSince = today.toEpochDay() - lastEntry.epochDay
            if (daysSince > ODOMETER_STALE_DAYS) {
                staleVehicles += vehicle.displayName to daysSince.toInt()
            }
        }
        when (staleVehicles.size) {
            0 -> Unit
            1 -> {
                val (vehicleName, daysSince) = staleVehicles.single()
                deps.notifier.postOdometerNudge(applicationContext, daysSince, vehicleName)
            }
            else -> deps.notifier.postOdometerNudgeForVehicles(applicationContext, staleVehicles.map { it.first })
        }
    }

    private fun insuranceLabel(
        context: Context,
        insurance: InsuranceEntity,
    ): String =
        when (insurance.typeName) {
            InsuranceTypeNames.OSAGO -> context.getString(R.string.notifications_insurance_osago)
            InsuranceTypeNames.KASKO -> context.getString(R.string.notifications_insurance_kasko)
            else ->
                insurance.typeName.ifBlank { context.getString(R.string.notifications_insurance_custom) }
        }

    private companion object {
        const val ODOMETER_STALE_DAYS = 21L
    }
}
