package com.carcarehelper.app.ui.settings

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.settings.ThemeSetting
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * Appearance card on the Settings tab: a three-option segmented row for the
 * app theme (System / Light / Dark). Dumb composable — the current setting
 * and the select callback come from [SettingsViewModel], which delegates to
 * the shared [com.carcarehelper.app.settings.ThemeSettingsStore]; MainActivity
 * collects the same store, so the theme flips live.
 */
@Composable
internal fun AppearanceSection(
    setting: ThemeSetting,
    onSelect: (ThemeSetting) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.appearance_section_title),
                style = MaterialTheme.typography.titleSmall,
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                ThemeSetting.entries.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = option == setting,
                        onClick = { onSelect(option) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = OPTIONS_COUNT),
                    ) {
                        Text(stringResource(option.labelRes()))
                    }
                }
            }
        }
    }
}

private fun ThemeSetting.labelRes(): Int =
    when (this) {
        ThemeSetting.SYSTEM -> R.string.theme_option_system
        ThemeSetting.LIGHT -> R.string.theme_option_light
        ThemeSetting.DARK -> R.string.theme_option_dark
    }

private const val OPTIONS_COUNT = 3

@Preview(showBackground = true)
@Composable
private fun AppearanceSectionPreview() {
    CarCareHelperTheme {
        AppearanceSection(
            setting = ThemeSetting.SYSTEM,
            onSelect = {},
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun AppearanceSectionRuPreview() {
    CarCareHelperTheme {
        AppearanceSection(
            setting = ThemeSetting.LIGHT,
            onSelect = {},
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AppearanceSectionDarkPreview() {
    CarCareHelperTheme {
        AppearanceSection(
            setting = ThemeSetting.DARK,
            onSelect = {},
        )
    }
}

@Preview(showBackground = true, fontScale = 1.3f)
@Composable
private fun AppearanceSectionLargeFontPreview() {
    CarCareHelperTheme {
        AppearanceSection(
            setting = ThemeSetting.SYSTEM,
            onSelect = {},
        )
    }
}
