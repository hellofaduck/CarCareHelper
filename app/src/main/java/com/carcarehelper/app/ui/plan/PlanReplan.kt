package com.carcarehelper.app.ui.plan

import kotlin.math.abs

/**
 * The due points of the copy «Перепланировать» creates when a plan is
 * finished. The entity tracks no created/started date, so the horizon comes
 * from the only date it knows — the due date, measured against today — and,
 * for the km dimension, from the due km against the current odometer:
 *
 * - a plan finished early keeps its remaining lead:
 *   new due = old due + (old due − today);
 * - a plan finished late mirrors its overdue span forward from today:
 *   new due = today + (today − old due);
 * - a due km shifts by the same rule against the current odometer, and is
 *   dropped when no reading anchors it.
 */
internal fun replannedDueEpochDay(
    dueEpochDay: Long?,
    todayEpochDay: Long,
): Long? = dueEpochDay?.let { due -> maxOf(due, todayEpochDay) + abs(due - todayEpochDay) }

/** The km twin of [replannedDueEpochDay]; null when no anchor or no due km exists. */
internal fun replannedDueKm(
    dueKm: Int?,
    currentOdometerKm: Int?,
): Int? = dueKm?.let { km -> currentOdometerKm?.let { current -> maxOf(km, current) + abs(km - current) } }
