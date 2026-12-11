package com.carcarehelper.app.ui.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The due points of the copy «Перепланировать» creates: the horizon comes
 * from the entity's own fields — the due date against today, the due km
 * against the current odometer (the rule lives in PlanReplan.kt).
 */
class PlanReplanTest {
    private val today = 20_000L

    @Test
    fun finishedEarly_keepsTheRemainingLead() {
        // Due in 30 days -> the same works return 30 days after the old due date.
        assertEquals(20_060L, replannedDueEpochDay(dueEpochDay = today + 30, todayEpochDay = today))
        // Due at 130,000 with the car at 108,500 -> the copy is due at 151,500.
        assertEquals(151_500, replannedDueKm(dueKm = 130_000, currentOdometerKm = 108_500))
    }

    @Test
    fun finishedLate_mirrorsTheOverdueSpanForward() {
        // 10 days overdue -> the works return in 10 days.
        assertEquals(today + 10, replannedDueEpochDay(dueEpochDay = today - 10, todayEpochDay = today))
        // The odometer passed the due km by 1,500 -> due 1,500 further.
        assertEquals(111_500, replannedDueKm(dueKm = 108_500, currentOdometerKm = 110_000))
    }

    @Test
    fun finishedOnTheDueDay_isDueAgainImmediately() {
        assertEquals(today, replannedDueEpochDay(dueEpochDay = today, todayEpochDay = today))
        assertEquals(110_000, replannedDueKm(dueKm = 110_000, currentOdometerKm = 110_000))
    }

    @Test
    fun withoutADateOrAnchor_theDimensionIsDropped() {
        assertNull(replannedDueEpochDay(dueEpochDay = null, todayEpochDay = today))
        assertNull(replannedDueKm(dueKm = 130_000, currentOdometerKm = null))
        assertNull(replannedDueKm(dueKm = null, currentOdometerKm = 108_500))
    }
}
