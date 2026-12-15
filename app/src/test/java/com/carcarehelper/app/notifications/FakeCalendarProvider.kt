package com.carcarehelper.app.notifications

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import org.robolectric.android.controller.ContentProviderController

/**
 * Minimal fake for the calendar authority: serves one configurable query
 * cursor and records inserts. Registered with the Robolectric content
 * resolver via [register].
 */
internal class FakeCalendarProvider {
    var calendarsCursor: Cursor? = null

    /**
     * When set, answers every query INSTEAD of [calendarsCursor], keyed by the
     * selection string — needed because the real provider filters rows by the
     * selection and the fake must emulate that for [CalendarEventWriter]'s
     * strict + fallback passes (a cursor served for the strict pass must not
     * reappear for the relaxed one).
     */
    var queryResponder: ((selection: String?) -> Cursor?)? = null

    /** Selection strings of all served queries, in order. */
    val queriedSelections = mutableListOf<String?>()

    /** When set, insert throws this instead of recording a row. */
    var insertException: RuntimeException? = null
    val insertedValues = mutableListOf<ContentValues>()

    /**
     * When set, delete throws this instead of answering [deletedRows] —
     * SecurityException models a missing/revoked WRITE_CALENDAR, other
     * RuntimeExceptions a provider rejection (unknown id).
     */
    var deleteException: RuntimeException? = null

    /** Rows delete reports as deleted (the real provider answers 0 for unknown ids). */
    var deletedRows: Int = 1

    /** Event ids of every delete call, in order (parsed from the appended id). */
    val deletedEventIds = mutableListOf<Long>()

    fun register() {
        ContentProviderController.of(Delegate()).create(CalendarContract.AUTHORITY)
    }

    private inner class Delegate : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            queriedSelections.add(selection)
            return queryResponder?.invoke(selection) ?: calendarsCursor
        }

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? {
            insertException?.let { throw it }
            values?.let { insertedValues.add(ContentValues(it)) }
            return ContentUris.withAppendedId(uri, insertedValues.size.toLong())
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            deleteException?.let { throw it }
            deletedEventIds.add(ContentUris.parseId(uri))
            return deletedRows
        }

        override fun getType(uri: Uri): String? = null
    }
}

/** Two writable calendars: id 1 (not primary), id 2 (primary) — primary listed second on purpose. */
internal fun primaryAndSecondaryCalendars(): Cursor =
    MatrixCursor(calendarColumns()).apply {
        addRow(arrayOf<Any>(1L, 0, CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR))
        addRow(arrayOf<Any>(2L, 1, CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR))
    }

/** A single non-primary writable calendar with id 5. */
internal fun singleCalendarCursor(): Cursor =
    MatrixCursor(calendarColumns()).apply {
        addRow(arrayOf<Any>(5L, 0, CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR))
    }

/** The calendar list with no rows at all. */
internal fun emptyCalendarCursor(): Cursor = MatrixCursor(calendarColumns())

/** A read-only primary (id 2) listed before a writable secondary (id 9). */
internal fun readOnlyPrimaryWithWritableSecondary(): Cursor =
    MatrixCursor(calendarColumns()).apply {
        addRow(arrayOf<Any>(2L, 1, CalendarContract.Calendars.CAL_ACCESS_READ))
        addRow(arrayOf<Any>(9L, 0, CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR))
    }

/**
 * The device-local "Phone" calendar (id 7): writable, but reporting
 * SYNC_EVENTS=0, so the strict pass of [CalendarEventWriter.pickCalendar]
 * must not see it — only the relaxed fallback pass. Same 3-column shape as
 * the other cursors; the provider never reads sync state from the cursor.
 */
internal fun localNonSyncingWritableCalendar(): Cursor =
    MatrixCursor(calendarColumns()).apply {
        addRow(arrayOf<Any>(7L, 0, CalendarContract.Calendars.CAL_ACCESS_OWNER))
    }

private fun calendarColumns() =
    arrayOf(
        CalendarContract.Calendars._ID,
        CalendarContract.Calendars.IS_PRIMARY,
        CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
    )
