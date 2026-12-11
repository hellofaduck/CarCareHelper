package com.carcarehelper.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.backup.RestorePlan
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.text.DateFormat
import java.util.Date

/**
 * Final "this replaces everything" gate before a staged restore is applied
 * (replace-all semantics — see docs/product.md §10a). Rendered by
 * [SettingsContent] while [BackupUiState.restore] holds a staged payload.
 */
@Composable
internal fun RestoreConfirmDialog(
    plan: RestorePlan,
    onReplace: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val date =
        DateFormat
            .getDateInstance(DateFormat.MEDIUM, locale)
            .format(Date(plan.createdAtEpochMillis))
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = modifier,
        title = { Text(stringResource(R.string.backup_restore_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.backup_restore_dialog_from, date),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(R.string.backup_restore_dialog_warning),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                plan.vehicleCount?.let { vehicles ->
                    Text(
                        text = stringResource(R.string.backup_restore_dialog_vehicles, vehicles),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        confirmButton = {
            // Error-colored on purpose: replacing ALL data must never happen
            // by accident, so the destructive word sits on the loud button.
            Button(
                onClick = onReplace,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
            ) {
                Text(stringResource(R.string.backup_restore_dialog_replace))
            }
        },
    )
}

private val PREVIEW_RESTORE_PLAN =
    RestorePlan(
        createdAtEpochMillis = 1_763_000_000_000L,
        csvRowCounts = mapOf("vehicles.csv" to 2, "operations.csv" to 11),
        attachmentCount = 3,
    )

@Preview(showBackground = true)
@Composable
private fun RestoreConfirmDialogPreview() {
    CarCareHelperTheme {
        RestoreConfirmDialog(
            plan = PREVIEW_RESTORE_PLAN,
            onReplace = {},
            onCancel = {},
        )
    }
}
