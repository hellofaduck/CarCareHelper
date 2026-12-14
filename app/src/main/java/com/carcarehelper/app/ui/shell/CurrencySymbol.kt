package com.carcarehelper.app.ui.shell

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import com.carcarehelper.app.settings.CurrencySetting

/**
 * The symbol of the currency selected in Settings ("₽", "$", "€", …) that
 * every cost display and cost-label formats with — the display half of
 * [CurrencySetting] (amounts are never converted, the symbol is the whole
 * change). [AppShell] provides the live value from
 * [com.carcarehelper.app.settings.CurrencySettingsStore]; the default keeps
 * previews and any unprovided subtree on the shipped currency, so they need
 * no explicit provider.
 */
val LocalCurrencySymbol: ProvidableCompositionLocal<String> =
    staticCompositionLocalOf { CurrencySetting.DEFAULT.symbol }
