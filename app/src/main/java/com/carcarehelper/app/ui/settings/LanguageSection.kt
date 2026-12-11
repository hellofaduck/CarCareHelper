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
import com.carcarehelper.app.settings.AppLanguage
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * Language card on the Settings tab: a three-option segmented row for the
 * per-app language (System / Русский / English). Language options use their
 * endonyms, so they read the same in every app locale. Dumb composable — the
 * current setting and the select callback come from [SettingsViewModel],
 * which applies the choice through the shared
 * [com.carcarehelper.app.settings.LocaleApplier]; appcompat then recreates
 * the activities, so the change lands immediately.
 */
@Composable
internal fun LanguageSection(
    language: AppLanguage,
    onSelect: (AppLanguage) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.language_section_title),
                style = MaterialTheme.typography.titleSmall,
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                AppLanguage.entries.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = option == language,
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

/** Language options keep their endonyms: only the System option translates. */
private fun AppLanguage.labelRes(): Int =
    when (this) {
        AppLanguage.SYSTEM -> R.string.language_option_system
        AppLanguage.RUSSIAN -> R.string.language_option_russian
        AppLanguage.ENGLISH -> R.string.language_option_english
    }

private const val OPTIONS_COUNT = 3

@Preview(showBackground = true)
@Composable
private fun LanguageSectionPreview() {
    CarCareHelperTheme {
        LanguageSection(
            language = AppLanguage.SYSTEM,
            onSelect = {},
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun LanguageSectionRuPreview() {
    CarCareHelperTheme {
        LanguageSection(
            language = AppLanguage.RUSSIAN,
            onSelect = {},
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun LanguageSectionDarkPreview() {
    CarCareHelperTheme {
        LanguageSection(
            language = AppLanguage.ENGLISH,
            onSelect = {},
        )
    }
}

@Preview(showBackground = true, fontScale = 1.3f)
@Composable
private fun LanguageSectionLargeFontPreview() {
    CarCareHelperTheme {
        LanguageSection(
            language = AppLanguage.SYSTEM,
            onSelect = {},
        )
    }
}
