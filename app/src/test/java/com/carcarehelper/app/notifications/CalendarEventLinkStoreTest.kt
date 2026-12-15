package com.carcarehelper.app.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Round-trip of the SharedPreferences-backed link store: reminder key →
 * calendar event id. One tracked event per key (a fresh [put] overwrites),
 * [remove] forgets, [keys] lists what the cleanup sweep can process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CalendarEventLinkStoreTest {
    private lateinit var store: SharedPrefsCalendarEventLinkStore

    @Before
    fun setUp() {
        store = SharedPrefsCalendarEventLinkStore(RuntimeEnvironment.getApplication())
    }

    @Test
    fun putThenRead_backAndForth() {
        store.put("plan:7:OVERDUE", 101L)
        assertEquals(101L, store.eventIdFor("plan:7:OVERDUE"))
        assertEquals(setOf("plan:7:OVERDUE"), store.keys())
    }

    @Test
    fun freshPut_overwritesThePreviousLink() {
        // A retried «в календарь» tap after a failed insert creates a NEW
        // event; the old one was never created, so the key tracks only the
        // latest id.
        store.put("insurance:3:overdue", 20L)
        store.put("insurance:3:overdue", 21L)
        assertEquals(21L, store.eventIdFor("insurance:3:overdue"))
        assertEquals(setOf("insurance:3:overdue"), store.keys())
    }

    @Test
    fun unknownKey_readsNull() {
        assertNull(store.eventIdFor("oil:9:APPROACHING"))
    }

    @Test
    fun remove_forgetsTheKey() {
        store.put("part:2:CRITICAL", 5L)
        store.remove("part:2:CRITICAL")
        assertNull(store.eventIdFor("part:2:CRITICAL"))
        assertEquals(emptySet<String>(), store.keys())
    }
}
