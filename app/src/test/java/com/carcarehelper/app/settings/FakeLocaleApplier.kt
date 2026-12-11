package com.carcarehelper.app.settings

import androidx.core.os.LocaleListCompat

/** In-memory [LocaleApplier] for tests: records every applied locale list. */
class FakeLocaleApplier(
    initial: LocaleListCompat = LocaleListCompat.getEmptyLocaleList(),
) : LocaleApplier {
    /** Every list passed to [apply], in order; empty when nothing applied. */
    val applied = mutableListOf<LocaleListCompat>()

    private var current = initial

    override fun currentLocales(): LocaleListCompat = current

    override fun apply(locales: LocaleListCompat) {
        applied += locales
        current = locales
    }
}
