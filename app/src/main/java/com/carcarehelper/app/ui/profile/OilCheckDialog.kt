package com.carcarehelper.app.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.parts.DateField
import com.carcarehelper.app.ui.parts.NumberField
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * «Записать проверку» dialog: date (today by default), optional odometer and
 * the measured level 0–100%. The level is a slider snapped to 20% steps — a
 * dipstick is read in rough fractions and finer steps only make picking
 * harder; the live «N%» label says the exact snapped value. A check is
 * always valid: every field has a default, Save cannot produce garbage.
 */
@Composable
internal fun OilCheckDialog(
    onDismiss: () -> Unit,
    onSave: (OilCheckInput) -> Unit,
) {
    var date by remember { mutableStateOf(LocalDate.now()) }
    var odometerText by remember { mutableStateOf("") }
    var levelPercent by remember { mutableIntStateOf(DEFAULT_LEVEL_PERCENT) }
    val sliderDescription = stringResource(R.string.oil_level_slider_cd, levelPercent)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.oil_check_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DateField(
                    value = date,
                    onValueChange = { date = it },
                    label = stringResource(R.string.oil_field_date),
                )
                NumberField(
                    value = odometerText,
                    onValueChange = { odometerText = it },
                    label = stringResource(R.string.oil_field_odometer),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Slider(
                        value = levelPercent.toFloat(),
                        onValueChange = { levelPercent = it.roundToInt() },
                        valueRange = 0f..100f,
                        steps = LEVEL_SLIDER_STEPS,
                        modifier =
                            Modifier
                                .weight(1f)
                                .semantics {
                                    contentDescription = sliderDescription
                                },
                    )
                    Text(
                        text = stringResource(R.string.oil_level_percent, levelPercent),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        OilCheckInput(
                            epochDay = date.toEpochDay(),
                            odometerKm = odometerText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull(),
                            levelPercent = levelPercent,
                        ),
                    )
                },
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

/** 4 snap points between the ends → the value moves in 20% steps. */
private const val LEVEL_SLIDER_STEPS = 4

/** A fresh check most often reads "full" — the least dragging from there. */
private const val DEFAULT_LEVEL_PERCENT = 100

@Preview(showBackground = true)
@Composable
private fun OilCheckDialogPreview() {
    CarCareHelperTheme {
        OilCheckDialog(
            onDismiss = {},
            onSave = {},
        )
    }
}
