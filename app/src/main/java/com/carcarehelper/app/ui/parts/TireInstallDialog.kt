package com.carcarehelper.app.ui.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.time.LocalDate

/**
 * Install confirmation: date defaults to today and odometer to the current
 * reading; the odometer baseline is required because set mileage is measured
 * from it. When another set is currently installed, the user also chooses its
 * fate — back to storage for a future swap (default) or retired for good.
 * Either way its mileage freezes at this swap's odometer.
 */
@Composable
internal fun TireInstallDialog(
    tireSetName: String,
    defaultOdometerKm: Int?,
    onDismiss: () -> Unit,
    onConfirm: (epochDay: Long, odometerKm: Int, oldSetToStorage: Boolean) -> Unit,
    currentInstalledSetName: String? = null,
    modifier: Modifier = Modifier,
) {
    var date by remember { mutableStateOf(LocalDate.now()) }
    var odometerText by remember { mutableStateOf(defaultOdometerKm?.toString() ?: "") }
    var odometerError by remember { mutableStateOf(false) }
    var oldSetToStorage by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = { Text(stringResource(R.string.tire_install_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.imePadding().verticalScroll(rememberScrollState()),
            ) {
                Text(text = stringResource(R.string.tire_install_text, tireSetName))
                DateField(
                    value = date,
                    onValueChange = { date = it },
                    label = stringResource(R.string.field_install_date),
                )
                NumberField(
                    value = odometerText,
                    onValueChange = {
                        odometerText = it
                        odometerError = false
                    },
                    label = stringResource(R.string.field_odometer_km),
                    errorText =
                        if (odometerError) {
                            stringResource(R.string.field_number_invalid)
                        } else {
                            null
                        },
                )
                if (currentInstalledSetName != null) {
                    Text(
                        text = stringResource(R.string.tire_install_old_set_label, currentInstalledSetName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = oldSetToStorage,
                            onClick = { oldSetToStorage = true },
                        )
                        Text(
                            text = stringResource(R.string.tire_install_old_store),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = !oldSetToStorage,
                            onClick = { oldSetToStorage = false },
                        )
                        Text(
                            text = stringResource(R.string.tire_install_old_retire),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val km = odometerText.toIntOrNull()
                    if (km == null) {
                        odometerError = true
                    } else {
                        onConfirm(date.toEpochDay(), km, oldSetToStorage)
                    }
                },
            ) {
                Text(stringResource(R.string.action_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/** Retire confirmation — retiring is final in the lifecycle state machine. */
@Composable
internal fun TireRetireDialog(
    tireSetName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = { Text(stringResource(R.string.tire_retire_title)) },
        text = {
            Text(
                text = stringResource(R.string.tire_retire_text, tireSetName),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.action_retire))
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
private fun TireInstallDialogPreview() {
    CarCareHelperTheme {
        TireInstallDialog(
            tireSetName = "Michelin Primacy 4",
            defaultOdometerKm = 120_000,
            onDismiss = {},
            onConfirm = { _, _, _ -> },
            currentInstalledSetName = "Nokian Hakkapeliitta R3",
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun TireRetireDialogPreview() {
    CarCareHelperTheme {
        TireRetireDialog(
            tireSetName = "Nokian Hakkapeliitta R3",
            onDismiss = {},
            onConfirm = {},
        )
    }
}
