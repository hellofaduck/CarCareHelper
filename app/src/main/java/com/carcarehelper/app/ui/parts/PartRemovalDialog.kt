package com.carcarehelper.app.ui.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.time.LocalDate

/**
 * «Снять» confirmation: when and at what odometer the part came off — today
 * and the current reading by default. Both are kept with the part as its wear
 * history, and the optional replacement form that follows starts at that very
 * point. The removal cannot be dated before the install, and its odometer
 * cannot be below the install reading.
 */
@Composable
internal fun PartRemovalDialog(
    part: PartEntity,
    defaultOdometerKm: Int?,
    onDismiss: () -> Unit,
    onConfirm: (epochDay: Long, odometerKm: Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var date by remember { mutableStateOf(LocalDate.now()) }
    var odometerText by remember { mutableStateOf(defaultOdometerKm?.toString().orEmpty()) }
    var showErrors by remember { mutableStateOf(false) }

    // 0 is the "date unknown" placeholder of parts imported without a history.
    val installDate = part.installedEpochDay.takeIf { it > 0 }?.let(LocalDate::ofEpochDay)
    val dateTooEarly = installDate != null && date.isBefore(installDate)
    // Local copy: the entity now lives in :shared (another module), so the
    // compiler refuses to smart-cast its public nullable property in place.
    val installedKm = part.installedKm
    val odometerBelowInstall =
        installedKm != null && (odometerText.toIntOrNull() ?: Int.MAX_VALUE) < installedKm

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            Text(stringResource(R.string.part_remove_title))
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.imePadding().verticalScroll(rememberScrollState()),
            ) {
                Text(stringResource(R.string.part_remove_text, part.name))
                DateField(
                    value = date,
                    onValueChange = {
                        date = it
                        showErrors = false
                    },
                    label = stringResource(R.string.field_removal_date),
                )
                if (showErrors && dateTooEarly) {
                    ErrorText(stringResource(R.string.field_removal_before_install))
                }
                NumberField(
                    value = odometerText,
                    onValueChange = {
                        odometerText = it
                        showErrors = false
                    },
                    label = stringResource(R.string.field_removal_odometer),
                    errorText =
                        if (showErrors && odometerBelowInstall) {
                            stringResource(R.string.field_removal_below_install)
                        } else {
                            null
                        },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (dateTooEarly || odometerBelowInstall) {
                        showErrors = true
                    } else {
                        onConfirm(date.toEpochDay(), odometerText.toIntOrNull())
                    }
                },
            ) {
                Text(stringResource(R.string.action_remove_part))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(start = 16.dp),
    )
}

@Preview(showBackground = true)
@Composable
private fun PartRemovalDialogPreview() {
    CarCareHelperTheme {
        PartRemovalDialog(
            part =
                PartEntity(
                    vehicleId = 1L,
                    name = "Engine oil",
                    installedEpochDay = 20_600,
                    installedKm = 100_000,
                    status = PartStatus.ACTIVE,
                ),
            defaultOdometerKm = 120_000,
            onDismiss = {},
            onConfirm = { _, _ -> },
        )
    }
}
