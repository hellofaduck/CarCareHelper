package com.carcarehelper.app.notifications

import com.carcarehelper.app.core.reminders.Reminder

/** What the «в календарь» tap does once the calendar permissions are in place. */
internal sealed interface CalendarInsertStep {
    /** The reminder is not overdue — insert the event silently on its due day. */
    data class Direct(
        val reminder: Reminder,
    ) : CalendarInsertStep

    /** The reminder's due day is already in the past — ask which day to use. */
    data class Reschedule(
        val reminder: Reminder,
    ) : CalendarInsertStep
}

/**
 * Overdue gate behind the «ask for the date» flow: a reminder whose due day
 * has passed must not silently create an event on a day that already slipped
 * by — the user picks the day instead. Dateless (km-based) and still-future
 * reminders keep the one-tap insert.
 */
internal fun calendarInsertStepOf(
    reminder: Reminder,
    todayEpochDay: Long,
): CalendarInsertStep {
    val dueDay = reminder.dueAtEpochDay
    return if (dueDay != null && dueDay < todayEpochDay) {
        CalendarInsertStep.Reschedule(reminder)
    } else {
        CalendarInsertStep.Direct(reminder)
    }
}
