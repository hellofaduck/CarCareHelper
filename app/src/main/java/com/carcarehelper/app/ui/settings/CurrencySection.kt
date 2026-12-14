package com.carcarehelper.app.ui.settings

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.settings.CurrencySetting
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/** The selected currency rendered as its invariant "code symbol" pair. */
private fun CurrencySetting.label(): String = "$code $symbol"

/**
 * Currency card on the Settings tab: a read-only field showing the current
 * currency that opens the picker menu (the PresetPickerField pattern of
 * PlanFormDialog). Picking persists through [SettingsViewModel] → the shared
 * [com.carcarehelper.app.settings.CurrencySettingsStore]; AppShell collects
 * the same store into [com.carcarehelper.app.ui.shell.LocalCurrencySymbol],
 * so every cost display flips live. Display-only: the picker changes the
 * symbol, never any stored amount.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CurrencySection(
    currency: CurrencySetting,
    onSelect: (CurrencySetting) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_currency),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(R.string.settings_currency_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ExposedDropdownMenuBox(
                expanded = menuExpanded,
                onExpandedChange = { menuExpanded = it },
            ) {
                OutlinedTextField(
                    value = currency.label(),
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.settings_currency)) },
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuExpanded)
                    },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                )
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    CurrencySetting.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label()) },
                            onClick = {
                                menuExpanded = false
                                onSelect(option)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CurrencySectionPreview() {
    CarCareHelperTheme {
        CurrencySection(
            currency = CurrencySetting.RUB,
            onSelect = {},
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun CurrencySectionRuPreview() {
    CarCareHelperTheme {
        CurrencySection(
            currency = CurrencySetting.EUR,
            onSelect = {},
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CurrencySectionDarkPreview() {
    CarCareHelperTheme {
        CurrencySection(
            currency = CurrencySetting.USD,
            onSelect = {},
        )
    }
}

@Preview(showBackground = true, fontScale = 1.3f)
@Composable
private fun CurrencySectionLargeFontPreview() {
    CarCareHelperTheme {
        CurrencySection(
            currency = CurrencySetting.PLN,
            onSelect = {},
        )
    }
}
