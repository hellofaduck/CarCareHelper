package com.carcarehelper.app.notifications

import android.content.ContentResolver
import android.content.ContentUris
import android.provider.CalendarContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * What the permanent-deletion flows call to keep the calendar in step: when
 * a reminder's source row dies for good, the event its «в календарь» tap
 * created must not haunt the user's calendar. Production wiring binds the
 * shared store and the app resolver (see the screens' dependency bundles);
 * tests bind fakes.
 */
fun interface CalendarEventCleanup {
    /**
     * Deletes every tracked event of reminder keys starting with [keyPrefix]
     * (e.g. "plan:7:", "oil:3:"). Silent best-effort — never throws.
     */
    fun deleteEvents(keyPrefix: String)
}

/**
 * The real cleanup behind [CalendarEventCleanup]. SILENT by design: a
 * missing WRITE_CALENDAR permission makes the provider reject every delete
 * (SecurityException) and so does a stale event id — both are skipped, as
 * is a delete reporting 0 rows (the user removed the event by hand).
 * Nothing ever propagates into the caller: a calendar hiccup must not fail
 * the deletion the user actually asked for. Every entry whose key matches
 * the prefix still leaves the store — its source row is gone either way, so
 * a retry could never succeed again.
 */
object CalendarEventCleaner {
    fun deleteEventsForKeyPrefix(
        store: CalendarEventLinkStore,
        contentResolver: ContentResolver,
        keyPrefix: String,
    ) {
        for (key in store.keys()) {
            if (!key.startsWith(keyPrefix)) continue
            val eventId = store.eventIdFor(key)
            if (eventId != null) {
                try {
                    contentResolver.delete(
                        ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
                        null,
                        null,
                    )
                } catch (_: SecurityException) {
                    // WRITE_CALENDAR missing or revoked mid-sweep — out of reach.
                } catch (_: RuntimeException) {
                    // The provider rejected the delete (stale/unknown id).
                }
            }
            store.remove(key)
        }
    }
}

/**
 * Production [CalendarEventCleanup] for the screens' dependency bundles: the
 * shared prefs link store plus the app's content resolver (the same
 * notification-store convention as [SharedPrefsShownReminderStore] — created
 * at the use site, no container entry).
 */
@Composable
fun rememberCalendarEventCleanup(): CalendarEventCleanup {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        CalendarEventCleanup { keyPrefix ->
            CalendarEventCleaner.deleteEventsForKeyPrefix(
                SharedPrefsCalendarEventLinkStore(context),
                context.contentResolver,
                keyPrefix,
            )
        }
    }
}
