package com.carcarehelper.app.notifications

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.provider.CalendarContract
import com.carcarehelper.app.core.reminders.Reminder
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.TimeZone

/** Outcome of a calendar insert attempt; drives user feedback and retry-ability. */
sealed interface CalendarInsertResult {
    /**
     * Event created; [eventId] is its Calendar Provider row id — tracked in
     * the link store so the event can be deleted together with its source
     * entity later (see [CalendarEventCleaner]).
     */
    data class Success(
        val eventId: Long,
    ) : CalendarInsertResult

    /** No visible, syncing, writable calendar to write into. */
    data object NoWritableCalendar : CalendarInsertResult

    /** The provider rejected the insert (or permission vanished mid-flight). */
    data object Error : CalendarInsertResult
}

/**
 * Writes a reminder into the device Calendar Provider. No account picker for
 * the MVP: the primary writable calendar is preferred, otherwise the first
 * writable calendar of the list — first among the visible+syncing ones, then
 * (fallback) among all visible ones, so a device whose only writable calendar
 * is the local, non-syncing "Phone" calendar still works. Everything is
 * local — no network access happens through this writer.
 */
object CalendarEventWriter {
    /**
     * Inserts an event for [reminder]; false when permission or calendar is
     * missing. [insertEventResult] carries the reason for the failure so
     * callers can surface it to the user.
     */
    fun insertEvent(
        context: Context,
        reminder: Reminder,
    ): Boolean = insertEventResult(context, reminder) is CalendarInsertResult.Success

    /**
     * Inserts an event and reports why it failed when it did. Callers must
     * keep the notification alive on every non-success so the action stays
     * retryable.
     */
    fun insertEventResult(
        context: Context,
        reminder: Reminder,
    ): CalendarInsertResult =
        if (!CalendarPermissions.hasWriteCalendarPermission(context)) {
            CalendarInsertResult.Error
        } else {
            val calendarId = pickCalendar(context.contentResolver)
            when (calendarId) {
                null -> CalendarInsertResult.NoWritableCalendar
                else -> insertGranted(context, reminder, calendarId)
            }
        }

    private fun insertGranted(
        context: Context,
        reminder: Reminder,
        calendarId: Long,
    ): CalendarInsertResult =
        try {
            val insertedUri =
                context.contentResolver.insert(
                    CalendarContract.Events.CONTENT_URI,
                    contentValues(context, reminder, calendarId),
                )
            if (insertedUri != null) {
                CalendarInsertResult.Success(ContentUris.parseId(insertedUri))
            } else {
                CalendarInsertResult.Error
            }
        } catch (_: SecurityException) {
            // Permission may have been revoked between check and insert — fail closed.
            CalendarInsertResult.Error
        } catch (_: RuntimeException) {
            // The provider can also reject the insert itself (a calendar that
            // turned out read-only or unsyncable). Fail closed rather than
            // crash the receiver that runs on the notification's tap.
            CalendarInsertResult.Error
        }

    /**
     * The primary writable calendar when present, else the first WRITABLE row
     * of the calendar list (read-only calendars such as Holidays would
     * silently swallow the insert). Null when the device has none (or the
     * permission was revoked).
     *
     * Two passes: strict first (visible, syncing, non-deleted), then a
     * fallback that drops the SYNC_EVENTS requirement. The fallback exists
     * because the only writable calendar on many devices — the device-local
     * "Phone" calendar (ACCOUNT_TYPE_LOCAL) — reports SYNC_EVENTS=0, as does
     * an account calendar with sync switched off; a strict-only query turned
     * every such insert into "no writable calendar" right after the user had
     * granted the permission (issue #9). Visibility stays required in both
     * passes: writing into a hidden calendar would recreate the same symptom
     * (the event exists but no calendar app shows it).
     */
    internal fun pickCalendar(resolver: ContentResolver): Long? =
        pickWithSelection(resolver, SELECTION_STRICT)
            ?: pickWithSelection(resolver, SELECTION_NO_SYNC_REQUIREMENT)

    private fun pickWithSelection(
        resolver: ContentResolver,
        selection: String,
    ): Long? =
        try {
            resolver
                .query(
                    CalendarContract.Calendars.CONTENT_URI,
                    arrayOf(
                        CalendarContract.Calendars._ID,
                        CalendarContract.Calendars.IS_PRIMARY,
                        CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
                    ),
                    selection,
                    null,
                    "${CalendarContract.Calendars.IS_PRIMARY} DESC",
                )?.use(::pickFrom)
        } catch (_: SecurityException) {
            null
        }

    /** The primary writable calendar id in [cursor], else the first writable row's id. */
    private fun pickFrom(cursor: Cursor): Long? {
        var firstWritableId: Long? = null
        while (cursor.moveToNext()) {
            val id = cursor.getLong(ID_COLUMN)
            val writable = cursor.getInt(ACCESS_COLUMN) >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR
            if (!writable) continue
            if (firstWritableId == null) firstWritableId = id
            if (!cursor.isNull(IS_PRIMARY_COLUMN) && cursor.getInt(IS_PRIMARY_COLUMN) == 1) return id
        }
        return firstWritableId
    }

    /**
     * Date-based reminders become all-day events (UTC midnight to midnight);
     * purely km-based ones a timed event today 10:00–11:00 local time.
     */
    private fun contentValues(
        context: Context,
        reminder: Reminder,
        calendarId: Long,
    ): ContentValues {
        val values = ContentValues()
        values.put(CalendarContract.Events.CALENDAR_ID, calendarId)
        values.put(CalendarContract.Events.TITLE, ReminderTexts.calendarEventTitle(context, reminder))
        values.put(CalendarContract.Events.DESCRIPTION, ReminderTexts.text(context, reminder))
        val dueDay = reminder.dueAtEpochDay
        if (dueDay != null) {
            val startMillis = dueDay * MILLIS_PER_DAY
            values.put(CalendarContract.Events.DTSTART, startMillis)
            values.put(CalendarContract.Events.DTEND, startMillis + MILLIS_PER_DAY)
            values.put(CalendarContract.Events.ALL_DAY, 1)
            values.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getTimeZone("UTC").id)
        } else {
            val zone = ZoneId.systemDefault()
            val start = LocalDate.now().atTime(DEFAULT_START_TIME).atZone(zone)
            values.put(CalendarContract.Events.DTSTART, start.toInstant().toEpochMilli())
            values.put(CalendarContract.Events.DTEND, start.plusHours(1).toInstant().toEpochMilli())
            values.put(CalendarContract.Events.ALL_DAY, 0)
            values.put(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
        }
        return values
    }

    private const val ID_COLUMN = 0
    private const val IS_PRIMARY_COLUMN = 1
    private const val ACCESS_COLUMN = 2
    private const val MILLIS_PER_DAY = 86_400_000L
    private val DEFAULT_START_TIME = LocalTime.of(10, 0)

    /** Visible, syncing, non-deleted calendars — the first, strict pass. */
    internal val SELECTION_STRICT =
        "${CalendarContract.Calendars.VISIBLE} = 1 AND " +
            "${CalendarContract.Calendars.SYNC_EVENTS} = 1 AND " +
            "${CalendarContract.Calendars.DELETED} = 0"

    /**
     * The fallback pass: visible and non-deleted, but no sync requirement —
     * local (SYNC_EVENTS=0) calendars are legitimate insert targets because
     * their events still show up in calendar apps on the device.
     */
    internal val SELECTION_NO_SYNC_REQUIREMENT =
        "${CalendarContract.Calendars.VISIBLE} = 1 AND " +
            "${CalendarContract.Calendars.DELETED} = 0"
}
