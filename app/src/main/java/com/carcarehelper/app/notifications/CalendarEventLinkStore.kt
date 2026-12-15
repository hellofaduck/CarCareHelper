package com.carcarehelper.app.notifications

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Tracks which calendar event each reminder's «в календарь» tap created:
 * reminder key → Calendar Provider event id. The map is the cleanup memory
 * behind [CalendarEventCleaner] — when the reminder's SOURCE row (a plan, a
 * policy, a part, an oil cadence) is deleted for good, its event goes with
 * it. One tracked event per key: a fresh insert overwrites the previous
 * link. An interface so tests can fake it (same pattern as
 * [ReminderDecisionStore]).
 */
interface CalendarEventLinkStore {
    /** The event id linked to [key], or null when none was tracked. */
    fun eventIdFor(key: String): Long?

    /** Links [key] to [eventId], replacing any previous link for it. */
    fun put(
        key: String,
        eventId: Long,
    )

    /** Every tracked reminder key. */
    fun keys(): Set<String>

    /** Forgets [key] — its event is gone or is no longer reachable. */
    fun remove(key: String)
}

/** SharedPreferences-backed [CalendarEventLinkStore]; survives process death. */
class SharedPrefsCalendarEventLinkStore(
    context: Context,
) : CalendarEventLinkStore {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun eventIdFor(key: String): Long? = prefs.getString(key, null)?.toLongOrNull()

    override fun put(
        key: String,
        eventId: Long,
    ) {
        prefs.edit { putString(key, eventId.toString()) }
    }

    override fun keys(): Set<String> = prefs.all.keys.toSet()

    override fun remove(key: String) {
        prefs.edit { remove(key) }
    }

    private companion object {
        const val PREFS_NAME = "notifications_calendar_event_links"
    }
}
