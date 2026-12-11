package com.carcarehelper.app.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * State holder for the Language card. The current language is read from the
 * [LocaleApplier] — the persisted truth lives inside appcompat, so there is
 * no app-side store to keep in sync. Applying a pick goes through the same
 * applier: appcompat persists it and recreates the activities, while the
 * optimistic flow update keeps the card marked for the brief moment before
 * recreation (and makes the holder testable with a fake applier).
 */
class LanguageSettingsController(
    private val localeApplier: LocaleApplier,
) {
    private val languageFlow = MutableStateFlow(localeApplier.currentLocales().toAppLanguage())

    /** The language currently shown as selected on the card. */
    val language: StateFlow<AppLanguage> = languageFlow.asStateFlow()

    /** Applies [language]; an empty locale list stands for "follow the system". */
    fun set(language: AppLanguage) {
        localeApplier.apply(language.toLocaleList())
        languageFlow.value = language
    }
}
