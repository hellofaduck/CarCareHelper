package com.carcarehelper.app.core.reminders

import com.carcarehelper.app.core.wear.Wear
import com.carcarehelper.app.core.wear.WearThreshold
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/**
 * A wear-tracked consumable part (oil, filters, tires…) eligible for
 * replacement reminders. Nulls mark "not tracked on that dimension".
 */
data class PartReminderInput(
    val partId: Long,
    val name: String,
    val installedEpochDay: Long?,
    val installedKm: Int?,
    val intervalKm: Int?,
    val intervalMonths: Int?,
)

/** An insurance policy with a known end date. */
data class InsuranceReminderInput(
    val insuranceId: Long,
    val label: String,
    val endEpochDay: Long,
)

/**
 * A planned maintenance item with its due point. Both due fields are
 * optional, mirroring the row: a plan without either is never reminded about.
 */
data class PlannedMaintenanceInput(
    val planId: Long,
    val title: String,
    val dueEpochDay: Long?,
    val dueKm: Int?,
)

/**
 * A vehicle's «проверить уровень масла» cadence fed to the engine together
 * with its latest recorded check. Two independent dimensions, mirroring the
 * codebase convention that nulls mark "not tracked on that dimension": the
 * days cadence counts from the last check's date, the optional km cadence
 * from its odometer — either is reminded about only when BOTH the reference
 * point and the interval exist. Callers pass an input when the reminder
 * config and at least one usable check exist — see [ReminderEngine.evaluate].
 */
data class OilReminderInput(
    val vehicleId: Long,
    val label: String,
    val lastCheckEpochDay: Long? = null,
    val intervalDays: Int? = null,
    val lastCheckKm: Int? = null,
    val intervalKm: Int? = null,
)

/** An open to-do item with a due date and an advance-reminder lead. */
data class TodoReminderInput(
    val todoId: Long,
    val title: String,
    val dueAtEpochDay: Long,
    val remindBeforeMinutes: Int,
)

/**
 * One notification-worthy fact, deduplicated by [key] on the consumer side.
 *
 * For parts and plans, [threshold] is set and [level] is null; for insurances
 * and to-dos it is the other way around ([level] is one of "30", "14", "3",
 * "overdue" or "due").
 * [dueAtEpochDay]/[dueAtKm] carry the best due-date/due-odometer estimate
 * available for the tracked dimension(s), null when not applicable.
 * [vehicleName] is filled in by the notification worker so every reminder
 * says which car it is about; the pure engine leaves it null.
 *
 * [subjectKey] names the thing reminded about beneath its levels — "part:<id>",
 * "insurance:<id>", "plan:<id>", "oil:<vehicleId>" or "todo:<id>" — and
 * [basis] is what the reminder rests on (a part's install point and service
 * life, a policy's end date, an oil check's date and interval, a plan's due
 * point, a to-do's due day plus its reminder lead). A user decision to
 * dismiss or snooze belongs to the subject and holds only while its basis
 * is unchanged: reinstalled parts, renewed policies, freshly recorded oil
 * checks, re-dated plans and re-dated or re-led to-dos remind again.
 */
data class Reminder(
    val key: String,
    val name: String,
    val threshold: WearThreshold?,
    val level: String?,
    val dueAtEpochDay: Long?,
    val dueAtKm: Int?,
    val vehicleName: String? = null,
    val subjectKey: String = "",
    val basis: String = "",
) {
    /**
     * Dedup key for the notification side: the level key PLUS the basis it
     * rests on. The bare [key] marks a subject-level "already told" state that
     * survives the item's due cycle — an oil check recorded anew, a policy
     * renewed or a part replaced would then NEVER notify again once it reaches
     * the same level. The basis inside the key makes every new due cycle a
     * fresh key, so the notification fires on the due TRANSITION of each cycle
     * while repeats within one cycle stay deduplicated.
     */
    val shownKey: String get() = "$key$SHOWN_KEY_SEPARATOR$basis"

    companion object {
        /**
         * Joins [key] and [basis] in [shownKey]. Never occurs inside a basis
         * (fields join with "|") and never inside a key ("part:<id>:<LEVEL>").
         */
        const val SHOWN_KEY_SEPARATOR = "#"

        /** The level key behind a shown key ("part:1:OVERDUE#a|b" → "part:1:OVERDUE"). */
        fun baseKeyOf(shownKey: String): String = shownKey.substringBefore(SHOWN_KEY_SEPARATOR)
    }
}

/** The computable km dimension of a part's wear. */
private data class KmDimension(
    val doneKm: Int,
    val intervalKm: Int,
    val dueAtKm: Int,
)

/** The computable time dimension of a part's wear. */
private data class TimeDimension(
    val daysElapsed: Int,
    val intervalDays: Int,
    val dueAtEpochDay: Long,
)

/**
 * Pure evaluation of what deserves a notification today.
 *
 * The engine emits at most one reminder per part/insurance — the one for the
 * level currently reached. Escalation over time (APPROACHING → CRITICAL →
 * OVERDUE, 30 → 14 → 3 → overdue) is handled by the stable [Reminder.key]:
 * notification code skips keys it has already shown.
 */
object ReminderEngine {
    private const val NEUTRAL_INTERVAL = 1
    private const val OIL_APPROACHING_FRACTION = 0.80f
    private const val INSURANCE_LEVEL_30_DAYS = "30"
    private const val INSURANCE_LEVEL_14_DAYS = "14"
    private const val INSURANCE_LEVEL_3_DAYS = "3"
    private const val INSURANCE_LEVEL_OVERDUE = "overdue"

    /** A plan becomes «soon» this many days before its due date — same as the Plan tab badge. */
    const val PLAN_SOON_DAYS = 14L

    /**
     * Evaluates all parts, insurances, plans and oil checks against
     * [today]/[currentKm].
     *
     * A part is evaluated on every interval dimension it can compute: km needs
     * both [PartReminderInput.installedKm] and [PartReminderInput.intervalKm],
     * time needs both [PartReminderInput.installedEpochDay] and
     * [PartReminderInput.intervalMonths]. The more worn dimension wins, per
     * [Wear.overallFraction]. Parts with no computable dimension are skipped.
     * Interval months are converted to days on the calendar (install date plus
     * N months), so February and 31-day months behave correctly.
     *
     * A [PlannedMaintenanceInput] is due once its date has passed or its
     * odometer target is reached (OVERDUE), or within [PLAN_SOON_DAYS] of the
     * date (APPROACHING) — exactly the thresholds the Plan tab's badge shows,
     * so the label the user sees is the notification they get. A plan with no
     * due date and no due odometer is never reminded about.
     *
     * An [OilReminderInput] counts from the LAST RECORDED CHECK on both of its
     * tracked dimensions: days since the check's date over the days interval,
     * and kilometres since the check's odometer over the km interval — the
     * more worn dimension wins, the same gentle two-step thresholds as the
     * time-only cadence has always used. A vehicle without a reminder config
     * or without a single check produces no oil reminder at all — the cadence
     * never starts from the config alone, only from a check the user actually
     * wrote down.
     *
     * A [TodoReminderInput] has no escalation levels — it fires exactly once
     * per due cycle, when [nowEpochMillis] reaches the due day's local
     * midnight pulled back by the reminder lead (key "todo:<id>:due", level
     * "due"). [nowEpochMillis] is the to-do clock: the notification worker
     * passes the wall clock, while the default of 0 keeps every to-do silent,
     * so existing callers and tests are unaffected. The basis names the due
     * day and the lead, so re-dating a to-do or changing its lead starts a
     * fresh notification cycle — the same basis semantics every other
     * reminder kind follows.
     *
     * LongParameterList is suppressed: the defaulted tail (oil, plans, todos,
     * nowEpochMillis) grows one orthogonal, backward-compatible input kind at
     * a time.
     */
    @Suppress("LongParameterList")
    fun evaluate(
        parts: List<PartReminderInput>,
        insurances: List<InsuranceReminderInput>,
        today: LocalDate,
        currentKm: Int,
        oil: List<OilReminderInput> = emptyList(),
        plans: List<PlannedMaintenanceInput> = emptyList(),
        todos: List<TodoReminderInput> = emptyList(),
        nowEpochMillis: Long = 0L,
    ): List<Reminder> =
        parts.mapNotNull { partReminder(it, today, currentKm) } +
            insurances.mapNotNull { insuranceReminder(it, today) } +
            plans.mapNotNull { planReminder(it, today, currentKm) } +
            oil.mapNotNull { oilReminder(it, today, currentKm) } +
            todos.mapNotNull { todoReminder(it, nowEpochMillis) }

    private fun partReminder(
        part: PartReminderInput,
        today: LocalDate,
        currentKm: Int,
    ): Reminder? {
        val kmDimension =
            part.intervalKm
                ?.takeIf { it > 0 }
                ?.let { interval ->
                    part.installedKm?.let { installed ->
                        KmDimension(
                            doneKm = currentKm - installed,
                            intervalKm = interval,
                            dueAtKm = installed + interval,
                        )
                    }
                }
        val timeDimension =
            part.intervalMonths
                ?.takeIf { it > 0 }
                ?.let { months ->
                    part.installedEpochDay?.let { LocalDate.fromEpochDays(it.toInt()) }?.let { installedDate ->
                        val dueDate = installedDate.plus(months, DateTimeUnit.MONTH)
                        TimeDimension(
                            daysElapsed = installedDate.daysUntil(today),
                            intervalDays = installedDate.daysUntil(dueDate),
                            dueAtEpochDay = dueDate.toEpochDays(),
                        )
                    }
                }

        val threshold =
            if (kmDimension == null && timeDimension == null) {
                WearThreshold.OK
            } else {
                Wear.threshold(
                    distanceDoneKm = kmDimension?.doneKm ?: 0,
                    intervalKm = kmDimension?.intervalKm ?: NEUTRAL_INTERVAL,
                    daysElapsed = timeDimension?.daysElapsed ?: 0,
                    intervalDays = timeDimension?.intervalDays ?: NEUTRAL_INTERVAL,
                )
            }
        return threshold
            .takeIf { it != WearThreshold.OK }
            ?.let { reached ->
                Reminder(
                    key = "part:${part.partId}:${reached.name}",
                    name = part.name,
                    threshold = reached,
                    level = null,
                    dueAtEpochDay = timeDimension?.dueAtEpochDay,
                    dueAtKm = kmDimension?.dueAtKm,
                    subjectKey = "part:${part.partId}",
                    basis =
                        listOf(
                            part.installedEpochDay,
                            part.installedKm,
                            part.intervalKm,
                            part.intervalMonths,
                        ).joinToString("|"),
                )
            }
    }

    private fun insuranceReminder(
        insurance: InsuranceReminderInput,
        today: LocalDate,
    ): Reminder? {
        val daysLeft = insurance.endEpochDay - today.toEpochDays()
        val level =
            when {
                daysLeft < 0 -> INSURANCE_LEVEL_OVERDUE
                daysLeft <= 3 -> INSURANCE_LEVEL_3_DAYS
                daysLeft <= 14 -> INSURANCE_LEVEL_14_DAYS
                daysLeft <= 30 -> INSURANCE_LEVEL_30_DAYS
                else -> return null
            }
        return Reminder(
            key = "insurance:${insurance.insuranceId}:$level",
            name = insurance.label,
            threshold = null,
            level = level,
            dueAtEpochDay = insurance.endEpochDay,
            dueAtKm = null,
            subjectKey = "insurance:${insurance.insuranceId}",
            basis = insurance.endEpochDay.toString(),
        )
    }

    /**
     * A plan's standing against [today]/[currentKm] — the exact thresholds
     * behind the engine's plan reminder: OVERDUE once the date has passed or
     * the odometer reached [dueKm], APPROACHING within [PLAN_SOON_DAYS] of the
     * date, null while quiet (also for a plan with neither a due date nor a
     * reached odometer). Shared with the Plan tab so the badge, the plan
     * reminder card and the notification can never disagree; [PlanReminders]
     * builds the tab's plan cards on top of it.
     */
    fun planDueThreshold(
        dueEpochDay: Long?,
        dueKm: Int?,
        today: LocalDate,
        currentKm: Int,
    ): WearThreshold? {
        val daysLeft = dueEpochDay?.let { it - today.toEpochDays() }
        val odometerReached = dueKm != null && currentKm >= dueKm
        return when {
            odometerReached || (daysLeft != null && daysLeft < 0) -> WearThreshold.OVERDUE
            daysLeft != null && daysLeft <= PLAN_SOON_DAYS -> WearThreshold.APPROACHING
            else -> null
        }
    }

    /**
     * A plan's due point — the date passing or the odometer reaching the
     * target — is what turns the Plan tab's badge into «Просрочено»; the same
     * computation here is what deserves a notification. The plan's due fields
     * are the basis: re-dating a plan starts a fresh reminder cycle, and
     * completing it (the row leaves the open plans) removes the reminder.
     */
    private fun planReminder(
        plan: PlannedMaintenanceInput,
        today: LocalDate,
        currentKm: Int,
    ): Reminder? {
        val threshold = planDueThreshold(plan.dueEpochDay, plan.dueKm, today, currentKm) ?: return null
        return Reminder(
            key = "plan:${plan.planId}:${threshold.name}",
            name = plan.title,
            threshold = threshold,
            level = null,
            dueAtEpochDay = plan.dueEpochDay,
            dueAtKm = plan.dueKm,
            subjectKey = "plan:${plan.planId}",
            basis = listOfNotNull(plan.dueEpochDay, plan.dueKm).joinToString("|").ifEmpty { "-" },
        )
    }

    /**
     * Wear of the oil check cadence on its tracked dimensions: days since the
     * last recorded check over the days interval, kilometres since the check's
     * odometer over the km interval. Two steps, no CRITICAL in between — a
     * gentle nudge, not an alarm: APPROACHING from 80% of the interval
     * (Wear's cut), OVERDUE past it, on whichever dimension is more worn.
     * A non-positive interval or a missing reference point means untracked;
     * with both dimensions untracked there is nothing to remind about.
     */
    private fun oilReminder(
        input: OilReminderInput,
        today: LocalDate,
        currentKm: Int,
    ): Reminder? {
        val lastCheckEpochDay = input.lastCheckEpochDay
        val intervalDays = input.intervalDays?.takeIf { it > 0 }
        val lastCheckKm = input.lastCheckKm
        val intervalKm = input.intervalKm?.takeIf { it > 0 }

        val timeFraction =
            if (lastCheckEpochDay != null && intervalDays != null) {
                Wear.timeFractionUnsaturated((today.toEpochDays() - lastCheckEpochDay).toInt(), intervalDays)
            } else {
                null
            }
        val kmFraction =
            if (lastCheckKm != null && intervalKm != null) {
                Wear.distanceFractionUnsaturated(currentKm - lastCheckKm, intervalKm)
            } else {
                null
            }
        if (timeFraction == null && kmFraction == null) return null

        val threshold = oilThreshold(maxOf(timeFraction ?: 0f, kmFraction ?: 0f))
        val dueAtEpochDay =
            if (lastCheckEpochDay != null && intervalDays != null) lastCheckEpochDay + intervalDays else null
        val dueAtKm =
            if (lastCheckKm != null && intervalKm != null) lastCheckKm + intervalKm else null
        // The basis names the dimensions the reminder actually rests on, so a
        // time-only cadence keeps its pre-km basis format byte for byte (a
        // check's stray odometer without a km interval must not start a new
        // notification cycle after the upgrade).
        val basis =
            listOfNotNull(
                lastCheckEpochDay?.takeIf { intervalDays != null },
                intervalDays?.takeIf { lastCheckEpochDay != null },
                lastCheckKm?.takeIf { intervalKm != null },
                intervalKm?.takeIf { lastCheckKm != null },
            ).joinToString("|")
        return threshold?.let { reached ->
            Reminder(
                key = "oil:${input.vehicleId}:${reached.name}",
                name = input.label,
                threshold = reached,
                level = null,
                dueAtEpochDay = dueAtEpochDay,
                dueAtKm = dueAtKm,
                subjectKey = "oil:${input.vehicleId}",
                basis = basis,
            )
        }
    }

    /** Null while the cadence is quiet; no CRITICAL — see [oilReminder]. */
    private fun oilThreshold(fractionOfInterval: Float): WearThreshold? =
        when {
            fractionOfInterval > 1f -> WearThreshold.OVERDUE
            fractionOfInterval >= OIL_APPROACHING_FRACTION -> WearThreshold.APPROACHING
            else -> null
        }

    /**
     * A to-do reminds once its lead window opens: the trigger is the due
     * day's local midnight pulled back by
     * [TodoReminderInput.remindBeforeMinutes], and [nowEpochMillis] is the
     * clock the caller brings (the notification worker passes the wall clock;
     * [ReminderEngine.evaluate]'s default of 0 keeps every to-do silent). The
     * basis names the due day and the lead: re-dating a to-do or changing its
     * lead starts a fresh notification cycle, mirroring the plan basis.
     */
    private fun todoReminder(
        input: TodoReminderInput,
        nowEpochMillis: Long,
    ): Reminder? {
        val trigger =
            LocalDate
                .fromEpochDays(input.dueAtEpochDay.toInt())
                .atStartOfDayIn(TimeZone.currentSystemDefault())
                .toEpochMilliseconds() - input.remindBeforeMinutes * 60_000L
        if (nowEpochMillis < trigger) return null
        return Reminder(
            key = "todo:${input.todoId}:due",
            name = input.title,
            threshold = null,
            level = "due",
            dueAtEpochDay = input.dueAtEpochDay,
            dueAtKm = null,
            subjectKey = "todo:${input.todoId}",
            basis = "${input.dueAtEpochDay}|${input.remindBeforeMinutes}",
        )
    }
}
