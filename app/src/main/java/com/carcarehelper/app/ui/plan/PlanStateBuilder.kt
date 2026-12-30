package com.carcarehelper.app.ui.plan

import com.carcarehelper.app.core.reminders.InsuranceReminderInput
import com.carcarehelper.app.core.reminders.PartReminderInput
import com.carcarehelper.app.core.reminders.PlanReminders
import com.carcarehelper.app.core.reminders.PlannedMaintenanceInput
import com.carcarehelper.app.core.reminders.ReminderEngine
import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.notifications.ReminderDecision
import java.time.LocalDate

/**
 * Assembles the Plan tab state from a car's snapshot. The reminder engine
 * says what deserves attention; the user's decisions then split that into
 * the reminders shown and the hidden ones — a decision counts only while the
 * reminder rests on the very same basis it had when it was made.
 */
internal fun buildPlanUiState(
    snapshot: PlanSnapshot,
    decisions: Map<String, ReminderDecision>,
    today: LocalDate,
): PlanUiState {
    val currentOdometerKm = snapshot.odometerEntries.maxOfOrNull { entry -> entry.km }
    val evaluated =
        ReminderEngine.evaluate(
            parts =
                snapshot.parts.map { part ->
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
                snapshot.insurances.map { insurance ->
                    InsuranceReminderInput(
                        insuranceId = insurance.id,
                        // The persisted kind: the stock id or the user's own
                        // name (the notification path localizes the ids; this
                        // UI-state label keeps the old raw-name behavior).
                        label = insurance.typeName,
                        endEpochDay = insurance.endEpochDay,
                    )
                },
            today = today.toKdx(),
            currentKm = currentOdometerKm ?: 0,
        )
    val planReminders =
        PlanReminders.cards(
            plans =
                snapshot.plannedItems.map { plan ->
                    PlannedMaintenanceInput(
                        planId = plan.id,
                        title = plan.title,
                        dueEpochDay = plan.dueEpochDay,
                        dueKm = plan.dueKm,
                    )
                },
            today = today.toKdx(),
            currentKm = currentOdometerKm ?: 0,
        )
    val (hidden, shown) =
        evaluated.partition { reminder ->
            decisions[reminder.subjectKey]?.silences(reminder.basis, today) == true
        }
    return PlanUiState(
        initialLoading = false,
        vehicle = snapshot.vehicle,
        reminders = shown,
        hiddenReminders = hidden,
        planReminders = planReminders,
        parts = snapshot.parts,
        currentOdometerKm = currentOdometerKm,
        insurances = snapshot.insurances,
        plannedItems = snapshot.plannedItems,
        cancelledItems = snapshot.cancelledItems,
        activeTodos = snapshot.activeTodos,
        archivedTodos = snapshot.archivedTodos,
        presets = snapshot.presets,
    )
}
