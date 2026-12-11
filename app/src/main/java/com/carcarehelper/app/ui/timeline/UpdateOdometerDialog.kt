package com.carcarehelper.app.ui.timeline

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.carcarehelper.app.core.odometer.OdometerPoint
import com.carcarehelper.app.core.odometer.OdometerStats
import com.carcarehelper.app.ui.parts.NumberField
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * "Update mileage" dialog opened from the timeline hero: one numeric field
 * prefilled with the current reading. A value below the last reading only
 * warns (same rule as the operation form); saving is never blocked by it.
 */
@Composable
internal fun UpdateOdometerDialog(
    currentKm: Int?,
    odometerPoints: List<OdometerPoint>,
    onDismiss: () -> Unit,
    onSave: (km: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var kmText by remember { mutableStateOf(currentKm?.toString() ?: "") }
    val km = kmText.toIntOrNull()
    val belowLast = km != null && !OdometerStats.isValidNewEntry(odometerPoints, km)

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = { Text(stringResource(R.string.timeline_update_odometer_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(
                    value = kmText,
                    onValueChange = { kmText = it },
                    label = stringResource(R.string.field_odometer_km),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (belowLast) {
                    Text(
                        text = stringResource(R.string.operation_odometer_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (km != null) onSave(km) },
                enabled = km != null,
            ) {
                Text(stringResource(R.string.action_save))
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
private fun UpdateOdometerDialogPreview() {
    CarCareHelperTheme {
        UpdateOdometerDialog(
            currentKm = 120_000,
            odometerPoints = listOf(OdometerPoint(epochDay = 20_500, km = 120_000)),
            onDismiss = {},
            onSave = {},
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun UpdateOdometerDialogDarkPreview() {
    CarCareHelperTheme {
        UpdateOdometerDialog(
            currentKm = 120_000,
            odometerPoints = listOf(OdometerPoint(epochDay = 20_500, km = 120_000)),
            onDismiss = {},
            onSave = {},
        )
    }
}
