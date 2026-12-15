package com.carcarehelper.app.notifications

import android.Manifest
import android.app.Application
import android.provider.CalendarContract
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.core.wear.WearThreshold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CalendarEventWriterTest {
    private lateinit var appContext: Application
    private lateinit var provider: FakeCalendarProvider

    @Before
    fun setUp() {
        appContext = RuntimeEnvironment.getApplication()
        provider = FakeCalendarProvider()
        provider.register()
    }

    @Test
    fun dateBasedReminderBecomesAllDayEventOnPrimaryCalendar() {
        grantCalendarPermissions()
        provider.calendarsCursor = primaryAndSecondaryCalendars()
        val dueDay = LocalDate.now().toEpochDay() + 10
        val reminder =
            Reminder(
                key = "insurance:1:14",
                name = "OSAGO",
                threshold = null,
                level = "14",
                dueAtEpochDay = dueDay,
                dueAtKm = null,
            )

        assertTrue(CalendarEventWriter.insertEvent(appContext, reminder))

        val values = provider.insertedValues.single()
        // Primary calendar (id 2) wins over the first listed (id 1).
        assertEquals(2L, values.getAsLong(CalendarContract.Events.CALENDAR_ID))
        assertEquals("OSAGO: expiry", values.getAsString(CalendarContract.Events.TITLE))
        assertEquals(1, values.getAsInteger(CalendarContract.Events.ALL_DAY))
        assertEquals(dueDay * MILLIS_PER_DAY, values.getAsLong(CalendarContract.Events.DTSTART))
        assertEquals(
            (dueDay + 1) * MILLIS_PER_DAY,
            values.getAsLong(CalendarContract.Events.DTEND),
        )
        assertEquals("UTC", values.getAsString(CalendarContract.Events.EVENT_TIMEZONE))
    }

    @Test
    fun rescheduledOverdueReminder_landsOnTheChosenDay() {
        // Issue #29: for an overdue reminder the picker hands the CHOSEN day
        // over as the reminder's dueAtEpochDay (a copy with the new day); the
        // writer turns that into an all-day event on the chosen day — a past
        // one being legitimate (the work was due back then).
        grantCalendarPermissions()
        provider.calendarsCursor = singleCalendarCursor()
        val chosenDay = LocalDate.now().toEpochDay() - 5

        val result =
            CalendarEventWriter.insertEventResult(
                appContext,
                reminderWithDueDay(chosenDay),
            )

        assertEquals(CalendarInsertResult.Success(eventId = 1L), result)
        val values = provider.insertedValues.single()
        assertEquals(1, values.getAsInteger(CalendarContract.Events.ALL_DAY))
        assertEquals(chosenDay * MILLIS_PER_DAY, values.getAsLong(CalendarContract.Events.DTSTART))
        assertEquals(
            (chosenDay + 1) * MILLIS_PER_DAY,
            values.getAsLong(CalendarContract.Events.DTEND),
        )
        assertEquals("UTC", values.getAsString(CalendarContract.Events.EVENT_TIMEZONE))
    }

    @Test
    fun kmBasedReminderBecomesTimedEventAtTenLocal() {
        grantCalendarPermissions()
        provider.calendarsCursor = singleCalendarCursor()
        val reminder =
            Reminder(
                key = "part:1:APPROACHING",
                name = "Engine oil",
                threshold = WearThreshold.APPROACHING,
                level = null,
                dueAtEpochDay = null,
                dueAtKm = 110_000,
            )

        assertTrue(CalendarEventWriter.insertEvent(appContext, reminder))

        val values = provider.insertedValues.single()
        assertEquals(5L, values.getAsLong(CalendarContract.Events.CALENDAR_ID))
        assertEquals("Engine oil: replacement", values.getAsString(CalendarContract.Events.TITLE))
        assertEquals(0, values.getAsInteger(CalendarContract.Events.ALL_DAY))
        val zone = ZoneId.systemDefault()
        val expectedStart =
            LocalDate
                .now()
                .atStartOfDay(zone)
                .plusHours(10)
                .toInstant()
                .toEpochMilli()
        assertEquals(expectedStart, values.getAsLong(CalendarContract.Events.DTSTART))
        assertEquals(expectedStart + MILLIS_PER_HOUR, values.getAsLong(CalendarContract.Events.DTEND))
        assertEquals(zone.id, values.getAsString(CalendarContract.Events.EVENT_TIMEZONE))
    }

    @Test
    fun noWritableCalendarInsertsNothing() {
        grantCalendarPermissions()
        provider.calendarsCursor = null
        val reminder = reminderWithDueDay(LocalDate.now().toEpochDay() + 10)

        assertFalse(CalendarEventWriter.insertEvent(appContext, reminder))
        assertTrue(provider.insertedValues.isEmpty())
    }

    @Test
    fun emptyCalendarProviderReportsNoWritableCalendar() {
        grantCalendarPermissions()
        provider.calendarsCursor = null

        val result =
            CalendarEventWriter.insertEventResult(
                appContext,
                reminderWithDueDay(LocalDate.now().toEpochDay() + 10),
            )

        assertEquals(CalendarInsertResult.NoWritableCalendar, result)
    }

    @Test
    fun providerRejectingInsertReportsError() {
        grantCalendarPermissions()
        provider.calendarsCursor = singleCalendarCursor()
        provider.insertException = RuntimeException("provider rejected the insert")

        val result =
            CalendarEventWriter.insertEventResult(
                appContext,
                reminderWithDueDay(LocalDate.now().toEpochDay() + 10),
            )

        assertEquals(CalendarInsertResult.Error, result)
        assertTrue(provider.insertedValues.isEmpty())
    }

    @Test
    fun successfulInsertReportsSuccess_andCarriesTheEventId() {
        grantCalendarPermissions()
        provider.calendarsCursor = singleCalendarCursor()

        val result =
            CalendarEventWriter.insertEventResult(
                appContext,
                reminderWithDueDay(LocalDate.now().toEpochDay() + 10),
            )

        // The fake provider appends the row number: the FIRST insert is id 1.
        assertEquals(CalendarInsertResult.Success(eventId = 1L), result)
        assertEquals(1, provider.insertedValues.size)
    }

    @Test
    fun withoutWritePermissionInsertIsSkipped() {
        // Robolectric grants manifest permissions by default — deny explicitly.
        shadowOf(appContext).denyPermissions(Manifest.permission.WRITE_CALENDAR)
        provider.calendarsCursor = singleCalendarCursor()
        val reminder = reminderWithDueDay(LocalDate.now().toEpochDay() + 10)

        assertFalse(CalendarEventWriter.insertEvent(appContext, reminder))
        assertTrue(provider.insertedValues.isEmpty())
    }

    @Test
    fun withoutReadPermissionInsertIsSkipped() {
        // The pick-calendar query needs READ_CALENDAR: with write alone it
        // used to throw SecurityException and surface a misleading
        // "no writable calendar" toast instead of an honest error.
        shadowOf(appContext).denyPermissions(Manifest.permission.READ_CALENDAR)
        provider.calendarsCursor = singleCalendarCursor()
        val reminder = reminderWithDueDay(LocalDate.now().toEpochDay() + 10)

        assertEquals(CalendarInsertResult.Error, CalendarEventWriter.insertEventResult(appContext, reminder))
        assertTrue(provider.insertedValues.isEmpty())
    }

    @Test
    fun pickCalendarPrefersPrimaryOverFirst() {
        provider.calendarsCursor = primaryAndSecondaryCalendars()
        val picked = CalendarEventWriter.pickCalendar(appContext.contentResolver)
        assertEquals(2L, picked)
    }

    @Test
    fun pickCalendarSkipsReadOnlyPrimary_forFirstWritableCalendar() {
        provider.calendarsCursor = readOnlyPrimaryWithWritableSecondary()

        val picked = CalendarEventWriter.pickCalendar(appContext.contentResolver)

        assertEquals(9L, picked)
    }

    @Test
    fun pickCalendarFallsBackToVisibleNonSyncingCalendar() {
        // Issue #9: the device-local "Phone" calendar (SYNC_EVENTS=0) is the
        // only writable calendar on many devices. The strict pass must miss
        // it, and the fallback pass must still pick it up.
        provider.queryResponder = { selection ->
            if (selection == CalendarEventWriter.SELECTION_STRICT) {
                emptyCalendarCursor()
            } else {
                localNonSyncingWritableCalendar()
            }
        }

        val picked = CalendarEventWriter.pickCalendar(appContext.contentResolver)

        assertEquals(7L, picked)
        // Two passes: strict first, then the relaxed one without the sync
        // requirement — but still restricted to visible calendars.
        assertEquals(
            listOf(
                CalendarEventWriter.SELECTION_STRICT,
                CalendarEventWriter.SELECTION_NO_SYNC_REQUIREMENT,
            ),
            provider.queriedSelections,
        )
        assertFalse(
            "fallback must not require syncing: ${CalendarEventWriter.SELECTION_NO_SYNC_REQUIREMENT}",
            CalendarEventWriter.SELECTION_NO_SYNC_REQUIREMENT.contains(
                CalendarContract.Calendars.SYNC_EVENTS,
            ),
        )
        assertTrue(
            "fallback must keep the visibility filter",
            CalendarEventWriter.SELECTION_NO_SYNC_REQUIREMENT.contains(CalendarContract.Calendars.VISIBLE),
        )
    }

    @Test
    fun insertIntoLocalNonSyncingCalendarSucceeds() {
        // Full end-to-end guard for the same setup: permission granted, the
        // only writable calendar is local and non-syncing → event inserted.
        grantCalendarPermissions()
        provider.queryResponder = { selection ->
            if (selection == CalendarEventWriter.SELECTION_STRICT) {
                emptyCalendarCursor()
            } else {
                localNonSyncingWritableCalendar()
            }
        }

        val result =
            CalendarEventWriter.insertEventResult(
                appContext,
                reminderWithDueDay(LocalDate.now().toEpochDay() + 10),
            )

        assertEquals(CalendarInsertResult.Success(eventId = 1L), result)
        assertEquals(7L, provider.insertedValues.single().getAsLong(CalendarContract.Events.CALENDAR_ID))
    }

    @Test
    fun strictPassIsPreferredOverFallback() {
        // A calendar visible in BOTH passes must come from the strict query,
        // not from the fallback, so syncing calendars keep priority.
        val strictOnly = { selection: String? ->
            if (selection == CalendarEventWriter.SELECTION_STRICT) {
                singleCalendarCursor()
            } else {
                localNonSyncingWritableCalendar()
            }
        }
        provider.queryResponder = strictOnly

        assertEquals(5L, CalendarEventWriter.pickCalendar(appContext.contentResolver))
    }

    private fun grantCalendarPermissions() {
        shadowOf(appContext).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
    }

    private fun reminderWithDueDay(dueDay: Long) =
        Reminder(
            key = "insurance:1:14",
            name = "OSAGO",
            threshold = null,
            level = "14",
            dueAtEpochDay = dueDay,
            dueAtKm = null,
        )

    private companion object {
        const val MILLIS_PER_DAY = 86_400_000L
        const val MILLIS_PER_HOUR = 3_600_000L
    }
}
