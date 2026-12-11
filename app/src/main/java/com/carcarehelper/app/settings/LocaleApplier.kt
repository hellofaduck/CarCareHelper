package com.carcarehelper.app.settings

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/**
 * Applies the app's per-app locales. An interface seam so tests (and
 * previews) substitute a fake instead of touching the global, persistent
 * [AppCompatDelegate] state.
 */
interface LocaleApplier {
    /** Locales currently in force; an empty list means "follow the system". */
    fun currentLocales(): LocaleListCompat

    /** Applies [locales]; an empty list resets the app to the system default. */
    fun apply(locales: LocaleListCompat)
}

/**
 * The real [LocaleApplier], backed by appcompat: it persists the choice
 * across process death (system storage on API 33+, its own storage below)
 * and recreates running activities so the change lands immediately. The app
 * deliberately keeps no second copy of the language — duplicating appcompat's
 * persistence would only risk the two stores disagreeing.
 */
class AppCompatLocaleApplier : LocaleApplier {
    override fun currentLocales(): LocaleListCompat = AppCompatDelegate.getApplicationLocales()

    override fun apply(locales: LocaleListCompat) {
        AppCompatDelegate.setApplicationLocales(locales)
    }
}
