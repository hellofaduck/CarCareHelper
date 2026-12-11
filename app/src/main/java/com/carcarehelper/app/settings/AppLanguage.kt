package com.carcarehelper.app.settings

import androidx.core.os.LocaleListCompat

/**
 * User's app-language preference: follow the system, or force Russian/English.
 * The choice itself is persisted by appcompat (see [LocaleApplier]) — the app
 * never stores it separately.
 */
enum class AppLanguage {
    SYSTEM,
    RUSSIAN,
    ENGLISH,
}

/** The per-app locales [AppLanguage] stands for; SYSTEM is the empty list. */
fun AppLanguage.toLocaleList(): LocaleListCompat =
    when (this) {
        AppLanguage.SYSTEM -> LocaleListCompat.getEmptyLocaleList()
        AppLanguage.RUSSIAN -> LocaleListCompat.forLanguageTags(RUSSIAN_TAG)
        AppLanguage.ENGLISH -> LocaleListCompat.forLanguageTags(ENGLISH_TAG)
    }

/**
 * Reads the language preference back from applied locales; an empty list
 * (or a language outside the app's supported pair) means "follow the system".
 */
fun LocaleListCompat.toAppLanguage(): AppLanguage =
    when (get(0)?.language) {
        RUSSIAN_TAG -> AppLanguage.RUSSIAN
        ENGLISH_TAG -> AppLanguage.ENGLISH
        else -> AppLanguage.SYSTEM
    }

private const val RUSSIAN_TAG = "ru"

private const val ENGLISH_TAG = "en"
