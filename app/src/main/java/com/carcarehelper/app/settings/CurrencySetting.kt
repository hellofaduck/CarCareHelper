package com.carcarehelper.app.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The currency whose symbol the UI shows next to every stored cost. Display
 * ONLY: amounts stay the plain Longs the user typed — switching a currency
 * never converts or rewrites any stored value, it changes the rendered symbol
 * alone (the app is local-only; there are no rates and never will be).
 *
 * The codes and symbols are invariant data (like the language endonyms), so
 * they deliberately live here and not in string resources; the settings UI
 * renders "code symbol" pairs straight from the entries.
 */
enum class CurrencySetting(
    val code: String,
    val symbol: String,
) {
    RUB("RUB", "₽"),
    USD("USD", "$"),
    EUR("EUR", "€"),
    KZT("KZT", "₸"),
    UAH("UAH", "₴"),
    GBP("GBP", "£"),
    TRY("TRY", "₺"),
    PLN("PLN", "zł"),
    CNY("CNY", "¥"),
    ;

    companion object {
        /** What ships and what an absent or unknown stored code falls back to. */
        val DEFAULT: CurrencySetting = RUB

        /** The entry standing for an ISO code, or null when unknown. */
        fun fromCode(code: String?): CurrencySetting? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Persists the selected [CurrencySetting] (ISO code) and exposes it as a
 * [StateFlow] so the Settings picker and every cost display react instantly.
 * An interface so tests and previews can swap the store (same pattern as
 * [ThemeSettingsStore]).
 */
interface CurrencySettingsStore {
    /** The current setting; emits again immediately after [set]. */
    val currency: StateFlow<CurrencySetting>

    /** Persists [currency] and updates the flow. */
    fun set(currency: CurrencySetting)
}

/** SharedPreferences-backed [CurrencySettingsStore]; survives process death. */
class SharedPrefsCurrencySettingsStore(
    context: Context,
) : CurrencySettingsStore {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val currencyFlow = MutableStateFlow(readCurrency())

    override val currency: StateFlow<CurrencySetting> = currencyFlow.asStateFlow()

    override fun set(currency: CurrencySetting) {
        prefs.edit { putString(KEY_CURRENCY_CODE, currency.code) }
        currencyFlow.value = currency
    }

    /** Unknown stored codes (e.g. from a future version) fall back to the default. */
    private fun readCurrency(): CurrencySetting =
        CurrencySetting.fromCode(prefs.getString(KEY_CURRENCY_CODE, null)) ?: CurrencySetting.DEFAULT

    private companion object {
        const val PREFS_NAME = "currency_settings"
        const val KEY_CURRENCY_CODE = "currency_code"
    }
}
