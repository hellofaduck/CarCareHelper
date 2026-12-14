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

/** Defaults, roundtrip and flow behavior of the currency settings store. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CurrencySettingsStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Before
    fun cleanPrefs() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }
    }

    @Test
    fun freshStore_defaultsToRub() {
        assertEquals(CurrencySetting.RUB, SharedPrefsCurrencySettingsStore(context).currency.value)
    }

    @Test
    fun set_roundtripsAcrossStoreInstances() {
        val store = SharedPrefsCurrencySettingsStore(context)

        store.set(CurrencySetting.EUR)

        assertEquals(CurrencySetting.EUR, store.currency.value)
        assertEquals(CurrencySetting.EUR, SharedPrefsCurrencySettingsStore(context).currency.value)

        store.set(CurrencySetting.RUB)

        assertEquals(CurrencySetting.RUB, SharedPrefsCurrencySettingsStore(context).currency.value)
    }

    @Test
    fun unknownStoredCode_fallsBackToDefault() {
        // A code written by a future version (or hand-edited prefs) must not
        // crash or surface as a blank symbol — same fallback contract as the
        // theme store's unknown-value branch.
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putString("currency_code", "XXX") }

        assertEquals(CurrencySetting.DEFAULT, SharedPrefsCurrencySettingsStore(context).currency.value)
    }

    @Test
    fun set_emitsNewValueToCollectors() =
        runTest {
            val store = SharedPrefsCurrencySettingsStore(context)
            val emissions = mutableListOf<CurrencySetting>()
            val collector =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    store.currency.toList(emissions)
                }

            store.set(CurrencySetting.USD)
            store.set(CurrencySetting.PLN)

            collector.cancel()
            assertEquals(listOf(CurrencySetting.RUB, CurrencySetting.USD, CurrencySetting.PLN), emissions)
        }

    /** The invariant "code symbol" data of the entries (display-only currency). */
    @Test
    fun entries_carryUniqueIsoCodesAndSymbols() {
        val codes = CurrencySetting.entries.map { it.code }
        assertEquals(codes.size, codes.distinct().size)
        CurrencySetting.entries.forEach { entry ->
            assertTrue(entry.symbol.isNotBlank())
            assertEquals(entry, CurrencySetting.fromCode(entry.code))
        }
        assertFalse(codes.contains(""))
    }

    @Test
    fun rubIsTheDefaultAndFirstEntry() {
        assertEquals(CurrencySetting.RUB, CurrencySetting.DEFAULT)
        assertEquals(CurrencySetting.RUB, CurrencySetting.entries.first())
        assertEquals("RUB", CurrencySetting.RUB.code)
        assertEquals("₽", CurrencySetting.RUB.symbol)
    }

    private companion object {
        const val PREFS_NAME = "currency_settings"
    }
}
