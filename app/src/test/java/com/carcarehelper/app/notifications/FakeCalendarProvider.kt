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

    /** When set, insert throws this instead of recording a row. */
    var insertException: RuntimeException? = null
    val insertedValues = mutableListOf<ContentValues>()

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
        ): Cursor? = calendarsCursor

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
        ): Int = 0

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

/** A read-only primary (id 2) listed before a writable secondary (id 9). */
internal fun readOnlyPrimaryWithWritableSecondary(): Cursor =
    MatrixCursor(calendarColumns()).apply {
        addRow(arrayOf<Any>(2L, 1, CalendarContract.Calendars.CAL_ACCESS_READ))
        addRow(arrayOf<Any>(9L, 0, CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR))
    }

private fun calendarColumns() =
    arrayOf(
        CalendarContract.Calendars._ID,
        CalendarContract.Calendars.IS_PRIMARY,
        CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
    )
