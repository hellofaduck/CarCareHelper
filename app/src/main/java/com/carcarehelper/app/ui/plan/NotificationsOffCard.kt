package com.carcarehelper.app.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * "Reminders are off" card at the top of the reminders section. Asking from
 * here, where the user is looking at what they would be reminded about, keeps
 * the permission request in context instead of on a cold launch.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NotificationsOffCard(
    showSettingsLink: Boolean,
    onEnable: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.notifications_off_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(R.string.notifications_off_text),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onEnable) {
                    Text(stringResource(R.string.notifications_off_enable))
                }
                if (showSettingsLink) {
                    TextButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.notifications_off_open_settings))
                    }
                }
            }
        }
    }
}

/**
 * Explains why the app asks before the system dialog is shown a second time
 * (the user already declined once).
 */
@Composable
internal fun NotificationRationaleDialog(
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.notifications_rationale_title)) },
        text = { Text(stringResource(R.string.notifications_rationale_text)) },
        confirmButton = {
            TextButton(onClick = onContinue) {
                Text(stringResource(R.string.action_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun NotificationsOffCardPreview() {
    CarCareHelperTheme {
        NotificationsOffCard(
            showSettingsLink = true,
            onEnable = {},
            onOpenSettings = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun NotificationRationaleDialogPreview() {
    CarCareHelperTheme {
        NotificationRationaleDialog(onContinue = {}, onDismiss = {})
    }
}
