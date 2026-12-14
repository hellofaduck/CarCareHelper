package com.carcarehelper.app.ui

import android.content.Context
import android.content.res.Configuration
import com.carcarehelper.app.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * The parameterized cost labels render the currency symbol where the ₽ used
 * to be baked in: the amount/cost format key and every label that carries the
 * symbol as `%1$s` (EN + RU), so a Settings currency pick changes them all.
 * Formatting uses literal amounts — [com.carcarehelper.app.ui.timeline.formatNumber]
 * depends on the platform locale and is not what's under test here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CurrencyStringsFormatTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun costAmountFmt_appendsTheSymbolAfterTheAmount() {
        assertEquals("1,234 €", context.getString(R.string.cost_amount_fmt, "1,234", "€"))
    }

    @Test
    fun enLabels_renderTheSelectedSymbol() {
        assertEquals("Parts cost, € (optional)", context.getString(R.string.field_parts_cost, "€"))
        assertEquals("Labor cost, € (optional)", context.getString(R.string.field_labor_cost, "€"))
        assertEquals("Total, €", context.getString(R.string.field_total_cost, "€"))
        assertEquals("Cost, €", context.getString(R.string.operation_item_cost, "€"))
        assertEquals("Cost €", context.getString(R.string.insurance_field_cost, "€"))
    }

    @Test
    fun ruLabels_renderTheSelectedSymbol() {
        val ru = context.createConfigurationContext(Configuration().apply { setLocale(Locale("ru")) })
        assertEquals("Стоимость запчастей, zł (необязательно)", ru.getString(R.string.field_parts_cost, "zł"))
        assertEquals("Стоимость работ, zł (необязательно)", ru.getString(R.string.field_labor_cost, "zł"))
        assertEquals("Итого, zł", ru.getString(R.string.field_total_cost, "zł"))
        assertEquals("Цена, zł", ru.getString(R.string.operation_item_cost, "zł"))
        assertEquals("Стоимость zł", ru.getString(R.string.insurance_field_cost, "zł"))
    }

    @Test
    fun settingsCurrencyCard_hasBothLocales() {
        val ru = context.createConfigurationContext(Configuration().apply { setLocale(Locale("ru")) })
        assertEquals("Currency", context.getString(R.string.settings_currency))
        assertEquals("Валюта", ru.getString(R.string.settings_currency))
        assertEquals(
            "Symbol shown next to costs. Stored amounts are not converted.",
            context.getString(R.string.settings_currency_summary),
        )
        assertEquals(
            "Символ у расходов. Сохранённые суммы не пересчитываются.",
            ru.getString(R.string.settings_currency_summary),
        )
    }
}
