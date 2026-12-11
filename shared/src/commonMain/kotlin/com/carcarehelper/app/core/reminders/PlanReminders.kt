package com.carcarehelper.app.core.reminders

import com.carcarehelper.app.core.wear.WearThreshold
import kotlinx.datetime.LocalDate

/**
 * The plan part of the Plan tab's «Напоминания» block: picks the plans the
 * reminder engine would notify about and orders them by urgency. The
 * thresholds are [ReminderEngine]'s own, so the cards on screen and the
 * notifications in the shade can never disagree about what is due.
 */
object PlanReminders {
    /**
     * The plans worth a reminder card: every open plan whose threshold is
     * reached — overdue, or due within [ReminderEngine.PLAN_SOON_DAYS] of the
     * date. Far-future plans and plans without any due point stay out — they
     * are not reminders yet. (Done and cancelled plans never reach this call:
     * the input comes from the same open-plans flow the coordinator reads.)
     */
    fun cards(
        plans: List<PlannedMaintenanceInput>,
        today: LocalDate,
        currentKm: Int,
    ): List<PlanReminder> =
        plans
            .mapNotNull { plan ->
                ReminderEngine.planDueThreshold(plan.dueEpochDay, plan.dueKm, today, currentKm)?.let { threshold ->
                    PlanReminder(
                        planId = plan.planId,
                        title = plan.title,
                        dueEpochDay = plan.dueEpochDay,
                        dueKm = plan.dueKm,
                        threshold = threshold,
                    )
                }
            }.sortedWith(urgency)

    /**
     * Overdue plans first, then the approaching ones by how close the due
     * point is: dated plans by due date, plans with the same date by due km,
     * km-only plans after the dated ones of the same urgency.
     */
    private val urgency =
        compareBy<PlanReminder>(
            { card -> if (card.threshold == WearThreshold.OVERDUE) 0 else 1 },
            { card -> card.dueEpochDay ?: Long.MAX_VALUE },
            { card -> card.dueKm ?: Int.MAX_VALUE },
        )
}
