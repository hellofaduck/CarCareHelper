package com.carcarehelper.app.core.reminders

import com.carcarehelper.app.core.wear.WearThreshold
import kotlinx.datetime.LocalDate

/**
 * Inputs for deciding whether to propose an oil-change maintenance plan item.
 * Null dimensions are treated as untracked.
 */
data class OilPlanProposalInput(
    val vehicleId: Long,
    val lastCheckEpochDay: Long?,
    val intervalDays: Int?,
    val lastCheckKm: Int? = null,
    val intervalKm: Int? = null,
    val currentKm: Int = 0,
    val today: LocalDate,
)

/**
 * A due oil-change proposal derived from [ReminderEngine].
 *
 * [windowKey] identifies the due window (`dueEpochDay|dueKm`) so dismissing the
 * proposal suppresses it for this window and re-proposes automatically once the
 * due day or due km materially changes.
 */
data class OilPlanProposal(
    val vehicleId: Long,
    val dueEpochDay: Long?,
    val dueKm: Int?,
    val threshold: WearThreshold,
    val windowKey: String,
)

/**
 * Evaluates whether an oil change is due by feeding [ReminderEngine.evaluate]
 * a single [OilReminderInput] carrying both dimensions of the cadence — the
 * days interval counting from the last check's date and the optional km
 * interval counting from its odometer. Returns null when not due or untracked.
 */
object OilPlanProposalEvaluator {
    fun evaluate(input: OilPlanProposalInput): OilPlanProposal? {
        val oilInput =
            OilReminderInput(
                vehicleId = input.vehicleId,
                label = "",
                lastCheckEpochDay = input.lastCheckEpochDay,
                intervalDays = input.intervalDays,
                lastCheckKm = input.lastCheckKm,
                intervalKm = input.intervalKm,
            )
        val reminders =
            ReminderEngine.evaluate(
                parts = emptyList(),
                insurances = emptyList(),
                today = input.today,
                currentKm = input.currentKm,
                oil = listOf(oilInput),
            )
        val worstThreshold = reminders.mapNotNull { it.threshold }.maxByOrNull { it.ordinal } ?: return null
        val dueDay = dueEpochDay(input)
        val dueKmValue = dueKm(input)
        return OilPlanProposal(
            vehicleId = input.vehicleId,
            dueEpochDay = dueDay,
            dueKm = dueKmValue,
            threshold = worstThreshold,
            windowKey = "${dueDay ?: ""}|${dueKmValue ?: ""}",
        )
    }

    private fun dueEpochDay(input: OilPlanProposalInput): Long? {
        val days = input.intervalDays?.takeIf { it > 0 } ?: return null
        return input.lastCheckEpochDay?.plus(days)
    }

    private fun dueKm(input: OilPlanProposalInput): Int? {
        val km = input.intervalKm?.takeIf { it > 0 } ?: return null
        return input.lastCheckKm?.plus(km)
    }
}
