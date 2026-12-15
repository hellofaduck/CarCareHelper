package com.carcarehelper.app.notifications

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * [CalendarEventCleaner] against the fake provider: deletes every event
 * tracked under the given key prefix, leaves other entities' events alone,
 * and stays silent through everything — a missing WRITE_CALENDAR (the
 * provider answers SecurityException), an event the user already deleted by
 * hand (0 rows) or a provider rejection. Matching store entries are cleaned
 * either way: their source row is gone, so a retry could never succeed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CalendarEventCleanerTest {
    private lateinit var appContext: Application
    private lateinit var provider: FakeCalendarProvider
    private lateinit var store: SharedPrefsCalendarEventLinkStore

    @Before
    fun setUp() {
        appContext = RuntimeEnvironment.getApplication()
        provider = FakeCalendarProvider()
        provider.register()
        store = SharedPrefsCalendarEventLinkStore(appContext)
        store.put("plan:7:OVERDUE", 101L)
        store.put("plan:7:APPROACHING", 102L)
        store.put("insurance:5:overdue", 103L)
        store.put("oil:9:OVERDUE", 104L)
    }

    @Test
    fun deletesEveryEventOfThePrefix_andCleansThoseEntries() {
        CalendarEventCleaner.deleteEventsForKeyPrefix(store, appContext.contentResolver, "plan:7:")

        assertEquals(setOf(101L, 102L), provider.deletedEventIds.toSet())
        assertNull(store.eventIdFor("plan:7:OVERDUE"))
        assertNull(store.eventIdFor("plan:7:APPROACHING"))
        // Foreign keys are untouched, both in the calendar and in the store.
        assertEquals(setOf("insurance:5:overdue", "oil:9:OVERDUE"), store.keys())
        assertFalse(provider.deletedEventIds.contains(103L))
    }

    @Test
    fun deleteReportingZeroRows_isSilent_andCleansTheEntry() {
        // The user removed the event manually: the provider deletes nothing.
        provider.deletedRows = 0

        CalendarEventCleaner.deleteEventsForKeyPrefix(store, appContext.contentResolver, "plan:7:")

        assertEquals(setOf(101L, 102L), provider.deletedEventIds.toSet())
        assertNull(store.eventIdFor("plan:7:OVERDUE"))
        assertNull(store.eventIdFor("plan:7:APPROACHING"))
        assertEquals(setOf("insurance:5:overdue", "oil:9:OVERDUE"), store.keys())
    }

    @Test
    fun providerRejectingTheDelete_neverThrowsIntoTheCaller() {
        // A stale/unknown id: the provider answers with SecurityException or
        // a runtime rejection — both must be swallowed, entry cleaned, and
        // the remaining events of the prefix still attempted.
        provider.deleteException = SecurityException("WRITE_CALENDAR is missing")

        CalendarEventCleaner.deleteEventsForKeyPrefix(store, appContext.contentResolver, "plan:7:")

        assertNull(store.eventIdFor("plan:7:OVERDUE"))
        assertNull(store.eventIdFor("plan:7:APPROACHING"))
        assertEquals(setOf("insurance:5:overdue", "oil:9:OVERDUE"), store.keys())

        provider.deleteException = RuntimeException("unknown id")
        store.put("plan:7:OVERDUE", 999L)

        CalendarEventCleaner.deleteEventsForKeyPrefix(store, appContext.contentResolver, "plan:7:")

        assertNull(store.eventIdFor("plan:7:OVERDUE"))
    }

    @Test
    fun unknownPrefix_isANoOp() {
        CalendarEventCleaner.deleteEventsForKeyPrefix(store, appContext.contentResolver, "part:42:")

        assertTrue(provider.deletedEventIds.isEmpty())
        assertEquals(
            setOf("plan:7:OVERDUE", "plan:7:APPROACHING", "insurance:5:overdue", "oil:9:OVERDUE"),
            store.keys(),
        )
    }
}
