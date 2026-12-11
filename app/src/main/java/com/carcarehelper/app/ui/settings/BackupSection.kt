package com.carcarehelper.app.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.backup.BackupController
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.text.DateFormat
import java.util.Date

/**
 * Status card of the automatic Google Drive backup (docs/product.md §10a):
 * whether a folder is configured and when the last backup ran, plus the
 * choose-folder / back-up-now / disable actions and the "Restore from backup"
 * entry point (state.restore). Dumb composable — state and callbacks come
 * from [SettingsViewModel].
 */
@Composable
internal fun BackupSection(
    state: BackupUiState,
    onChooseFolder: () -> Unit,
    onBackupNow: () -> Unit,
    onDisable: () -> Unit,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.backup_section_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text =
                    stringResource(
                        if (state.treeUri != null) {
                            R.string.backup_status_configured
                        } else {
                            R.string.backup_hint_not_configured
                        },
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.treeUri == null) {
                FilledTonalButton(
                    onClick = onChooseFolder,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.backup_action_choose_folder))
                }
            } else {
                Text(
                    text = lastBackupLabel(state.lastBackupEpochMillis),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(
                    onClick = onBackupNow,
                    enabled = !state.running,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text =
                            stringResource(
                                if (state.running) {
                                    R.string.backup_running
                                } else {
                                    R.string.backup_action_backup_now
                                },
                            ),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onChooseFolder) {
                        Text(stringResource(R.string.backup_action_change_folder))
                    }
                    TextButton(onClick = onDisable) {
                        Text(stringResource(R.string.backup_action_disable))
                    }
                }
            }
            // Phone-change restore; independent of whether a Drive folder is
            // configured — the zip can come from anywhere the picker offers.
            OutlinedButton(
                onClick = onRestore,
                enabled = !state.restore.working && !state.running,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text =
                        stringResource(
                            if (state.restore.restoring) {
                                R.string.backup_restore_running
                            } else {
                                R.string.backup_restore_action
                            },
                        ),
                )
            }
        }
    }
}

/** Localized date+time of the last backup, or the "never" hint. */
@Composable
private fun lastBackupLabel(epochMillis: Long?): String =
    if (epochMillis == null) {
        stringResource(R.string.backup_last_never)
    } else {
        val locale = LocalConfiguration.current.locales[0]
        val formatted =
            DateFormat
                .getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)
                .format(Date(epochMillis))
        stringResource(R.string.backup_last_run, formatted)
    }

/** Real backup settings store + runner bound to the app container. */
@Composable
internal fun rememberBackupController(): BackupController {
    val container = appContainer()
    return remember { container.backupController() }
}

/** Best-effort release of the persisted tree grant when backup is disabled. */
internal fun releasePersistedGrant(
    context: Context,
    treeUri: String,
) {
    runCatching {
        context.contentResolver.releasePersistableUriPermission(
            Uri.parse(treeUri),
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }
}

/** Snackbar text for a one-shot backup event. */
internal fun backupEventMessage(
    context: Context,
    event: BackupUiEvent,
): String =
    when (event) {
        BackupUiEvent.FolderSaved -> context.getString(R.string.backup_result_folder_saved)
        BackupUiEvent.Disabled -> context.getString(R.string.backup_result_disabled)
        is BackupUiEvent.Succeeded -> context.getString(R.string.backup_result_success, event.fileName)
        BackupUiEvent.NoFolder -> context.getString(R.string.backup_result_no_folder)
        is BackupUiEvent.Failed -> context.getString(R.string.backup_result_failed, event.message)
    }

private const val PREVIEW_LAST_BACKUP = 1_763_000_000_000L

@Preview(showBackground = true)
@Composable
private fun BackupSectionUnconfiguredPreview() {
    CarCareHelperTheme {
        BackupSection(
            state = BackupUiState(),
            onChooseFolder = {},
            onBackupNow = {},
            onDisable = {},
            onRestore = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun BackupSectionConfiguredPreview() {
    CarCareHelperTheme {
        BackupSection(
            state = BackupUiState(treeUri = "content://preview", lastBackupEpochMillis = PREVIEW_LAST_BACKUP),
            onChooseFolder = {},
            onBackupNow = {},
            onDisable = {},
            onRestore = {},
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun BackupSectionConfiguredRuPreview() {
    CarCareHelperTheme {
        BackupSection(
            state = BackupUiState(treeUri = "content://preview", lastBackupEpochMillis = PREVIEW_LAST_BACKUP),
            onChooseFolder = {},
            onBackupNow = {},
            onDisable = {},
            onRestore = {},
        )
    }
}

@Preview(showBackground = true, fontScale = 1.3f)
@Composable
private fun BackupSectionConfiguredLargeFontPreview() {
    CarCareHelperTheme {
        BackupSection(
            state = BackupUiState(treeUri = "content://preview", lastBackupEpochMillis = PREVIEW_LAST_BACKUP),
            onChooseFolder = {},
            onBackupNow = {},
            onDisable = {},
            onRestore = {},
        )
    }
}
