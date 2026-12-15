package com.carcarehelper.app.notifications

import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.core.wear.WearThreshold
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The overdue gate of the «в календарь» flow (issue #29): only a reminder
 * whose due DAY is strictly in the past must ask for the event date —
 * due-today, still-future and dateless (km-based) reminders keep the silent
 * one-tap insert.
 */
class CalendarInsertStepTest {
    private val base =
        Reminder(
            key = "part:1:OVERDUE",
            name = "Engine oil",
            threshold = WearThreshold.OVERDUE,
            level = null,
            dueAtEpochDay = null,
            dueAtKm = null,
        )

    @Test
    fun overdueReminder_asksForTheEventDate() {
        val overdue = base.copy(dueAtEpochDay = 20_000L)
        assertEquals(CalendarInsertStep.Reschedule(overdue), calendarInsertStepOf(overdue, todayEpochDay = 20_001L))
    }

    @Test
    fun dueToday_insertsDirectly() {
        val dueToday = base.copy(dueAtEpochDay = 20_001L)
        assertEquals(CalendarInsertStep.Direct(dueToday), calendarInsertStepOf(dueToday, todayEpochDay = 20_001L))
    }

    @Test
    fun futureDueDate_insertsDirectly() {
        val future = base.copy(dueAtEpochDay = 20_010L)
        assertEquals(CalendarInsertStep.Direct(future), calendarInsertStepOf(future, todayEpochDay = 20_001L))
    }

    @Test
    fun datelessKmBasedReminder_insertsDirectly() {
        val kmBased = base.copy(dueAtKm = 110_000)
        assertEquals(CalendarInsertStep.Direct(kmBased), calendarInsertStepOf(kmBased, todayEpochDay = 20_001L))
    }
}
