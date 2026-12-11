package com.carcarehelper.app.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** User's app-theme preference: follow the system, or force light/dark. */
enum class ThemeSetting {
    SYSTEM,
    LIGHT,
    DARK,
}

/**
 * Persists the [ThemeSetting] and exposes it as a [StateFlow] so both
 * MainActivity (theme wrapper) and the Appearance card react instantly.
 * An interface so tests and previews can swap the store.
 */
interface ThemeSettingsStore {
    /** The current setting; emits again immediately after [set]. */
    val setting: StateFlow<ThemeSetting>

    /** Persists [setting] and updates the flow. */
    fun set(setting: ThemeSetting)
}

/** SharedPreferences-backed [ThemeSettingsStore]; survives process death. */
class SharedPrefsThemeSettingsStore(
    context: Context,
) : ThemeSettingsStore {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val settingFlow = MutableStateFlow(readSetting())

    override val setting: StateFlow<ThemeSetting> = settingFlow.asStateFlow()

    override fun set(setting: ThemeSetting) {
        prefs.edit { putString(KEY_THEME, setting.name) }
        settingFlow.value = setting
    }

    /** Unknown stored values (e.g. from an older app version) fall back to SYSTEM. */
    private fun readSetting(): ThemeSetting {
        val stored = prefs.getString(KEY_THEME, null) ?: return ThemeSetting.SYSTEM
        return ThemeSetting.entries.firstOrNull { it.name == stored } ?: ThemeSetting.SYSTEM
    }

    private companion object {
        const val PREFS_NAME = "theme_settings"
        const val KEY_THEME = "theme"
    }
}
