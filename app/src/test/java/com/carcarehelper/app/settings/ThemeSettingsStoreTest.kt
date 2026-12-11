package com.carcarehelper.app.settings

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Defaults, roundtrip and flow behavior of the theme settings store. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThemeSettingsStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Before
    fun cleanPrefs() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }
    }

    @Test
    fun freshStore_defaultsToSystem() {
        assertEquals(ThemeSetting.SYSTEM, SharedPrefsThemeSettingsStore(context).setting.value)
    }

    @Test
    fun set_roundtripsAcrossStoreInstances() {
        val store = SharedPrefsThemeSettingsStore(context)

        store.set(ThemeSetting.DARK)

        assertEquals(ThemeSetting.DARK, store.setting.value)
        assertEquals(ThemeSetting.DARK, SharedPrefsThemeSettingsStore(context).setting.value)

        store.set(ThemeSetting.LIGHT)

        assertEquals(ThemeSetting.LIGHT, SharedPrefsThemeSettingsStore(context).setting.value)
    }

    @Test
    fun set_emitsNewValueToCollectors() =
        runTest {
            val store = SharedPrefsThemeSettingsStore(context)
            val emissions = mutableListOf<ThemeSetting>()
            val collector =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    store.setting.toList(emissions)
                }

            store.set(ThemeSetting.DARK)
            store.set(ThemeSetting.SYSTEM)

            collector.cancel()
            assertEquals(listOf(ThemeSetting.SYSTEM, ThemeSetting.DARK, ThemeSetting.SYSTEM), emissions)
        }

    @Test
    fun unknownPersistedValue_fallsBackToSystem() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_THEME, "OLED")
        }

        assertEquals(ThemeSetting.SYSTEM, SharedPrefsThemeSettingsStore(context).setting.value)
    }

    private companion object {
        const val PREFS_NAME = "theme_settings"
        const val KEY_THEME = "theme"
    }
}
