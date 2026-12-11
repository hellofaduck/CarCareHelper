package com.carcarehelper.app.settings

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Defaults, roundtrip and flow behavior of the timeline settings store. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimelineSettingsStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Before
    fun cleanPrefs() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }
    }

    @Test
    fun freshStore_defaultsToShowOdometerChanges() {
        assertTrue(SharedPrefsTimelineSettingsStore(context).showOdometerChanges.value)
    }

    @Test
    fun freshStore_defaultsToHideTimelineFilters() {
        assertFalse(SharedPrefsTimelineSettingsStore(context).showTimelineFilters.value)
    }

    @Test
    fun set_roundtripsAcrossStoreInstances() {
        val store = SharedPrefsTimelineSettingsStore(context)

        store.setShowOdometerChanges(false)

        assertFalse(store.showOdometerChanges.value)
        assertFalse(SharedPrefsTimelineSettingsStore(context).showOdometerChanges.value)

        store.setShowOdometerChanges(true)

        assertTrue(SharedPrefsTimelineSettingsStore(context).showOdometerChanges.value)
    }

    @Test
    fun setTimelineFilters_roundtripsAcrossStoreInstances() {
        val store = SharedPrefsTimelineSettingsStore(context)

        store.setShowTimelineFilters(true)

        assertTrue(store.showTimelineFilters.value)
        assertTrue(SharedPrefsTimelineSettingsStore(context).showTimelineFilters.value)

        store.setShowTimelineFilters(false)

        assertFalse(SharedPrefsTimelineSettingsStore(context).showTimelineFilters.value)
    }

    @Test
    fun setTimelineFilters_emitsNewValueToCollectors() =
        runTest {
            val store = SharedPrefsTimelineSettingsStore(context)
            val emissions = mutableListOf<Boolean>()
            val collector =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    store.showTimelineFilters.toList(emissions)
                }

            store.setShowTimelineFilters(true)
            store.setShowTimelineFilters(false)

            collector.cancel()
            assertEquals(listOf(false, true, false), emissions)
        }

    @Test
    fun set_emitsNewValueToCollectors() =
        runTest {
            val store = SharedPrefsTimelineSettingsStore(context)
            val emissions = mutableListOf<Boolean>()
            val collector =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    store.showOdometerChanges.toList(emissions)
                }

            store.setShowOdometerChanges(false)
            store.setShowOdometerChanges(true)

            collector.cancel()
            assertEquals(listOf(true, false, true), emissions)
        }

    private companion object {
        const val PREFS_NAME = "timeline_settings"
    }
}
