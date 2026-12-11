package com.carcarehelper.app.core.reminders

import com.carcarehelper.app.core.wear.WearThreshold

/**
 * A plan reminder for the Plan tab's «Напоминания» block: an open plan whose
 * due point the engine counts as reached or near ([threshold]), carrying the
 * due fields as entered. Nulls mark "not tracked on that dimension".
 */
data class PlanReminder(
    val planId: Long,
    val title: String,
    val dueEpochDay: Long?,
    val dueKm: Int?,
    val threshold: WearThreshold,
)
