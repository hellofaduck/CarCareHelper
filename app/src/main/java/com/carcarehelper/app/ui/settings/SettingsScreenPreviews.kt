package com.carcarehelper.app.ui.settings

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.carcarehelper.app.settings.ThemeSetting
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * Previews of the Settings tab content (kept in a sibling file so the screen
 * file stays lean): unconfigured and configured light/dark, RU and 1.3x font
 * scale.
 */
private const val PREVIEW_LAST_BACKUP = 1_763_000_000_000L

private val NOOP_ACTIONS = SettingsActions()

@Preview(showBackground = true)
@Composable
private fun SettingsContentUnconfiguredPreview() {
    CarCareHelperTheme {
        SettingsContent(
            state =
                SettingsCardsState(
                    backup = BackupUiState(),
                    theme = ThemeSetting.SYSTEM,
                ),
            actions = NOOP_ACTIONS,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsContentConfiguredPreview() {
    CarCareHelperTheme {
        SettingsContent(
            state =
                SettingsCardsState(
                    backup = BackupUiState(treeUri = "content://preview", lastBackupEpochMillis = PREVIEW_LAST_BACKUP),
                    theme = ThemeSetting.LIGHT,
                ),
            actions = NOOP_ACTIONS,
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun SettingsContentRuPreview() {
    CarCareHelperTheme {
        SettingsContent(
            state =
                SettingsCardsState(
                    backup = BackupUiState(treeUri = "content://preview", lastBackupEpochMillis = PREVIEW_LAST_BACKUP),
                    theme = ThemeSetting.SYSTEM,
                ),
            actions = NOOP_ACTIONS,
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SettingsContentDarkPreview() {
    CarCareHelperTheme {
        SettingsContent(
            state =
                SettingsCardsState(
                    backup = BackupUiState(treeUri = "content://preview", lastBackupEpochMillis = PREVIEW_LAST_BACKUP),
                    theme = ThemeSetting.DARK,
                ),
            actions = NOOP_ACTIONS,
        )
    }
}

@Preview(showBackground = true, fontScale = 1.3f)
@Composable
private fun SettingsContentLargeFontPreview() {
    CarCareHelperTheme {
        SettingsContent(
            state =
                SettingsCardsState(
                    backup = BackupUiState(treeUri = "content://preview", lastBackupEpochMillis = PREVIEW_LAST_BACKUP),
                    theme = ThemeSetting.SYSTEM,
                ),
            actions = NOOP_ACTIONS,
        )
    }
}
