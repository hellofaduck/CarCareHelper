package com.carcarehelper.app.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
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
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * Minimal "add vehicle" dialog (empty garage and the switcher's "+ Add vehicle"):
 * make and model are required, the name is optional — a car without one is
 * shown as "make model". The full profile form lives in the profile dialog.
 */
@Composable
internal fun AddVehicleDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, make: String, model: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var name by remember { mutableStateOf("") }
    var make by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var makeError by remember { mutableStateOf(false) }
    var modelError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = { Text(stringResource(R.string.add_vehicle_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.field_vehicle_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = make,
                    onValueChange = {
                        make = it
                        makeError = false
                    },
                    label = { Text(stringResource(R.string.field_vehicle_make)) },
                    isError = makeError,
                    supportingText =
                        if (makeError) {
                            { Text(stringResource(R.string.field_vehicle_make_empty)) }
                        } else {
                            null
                        },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = {
                        model = it
                        modelError = false
                    },
                    label = { Text(stringResource(R.string.field_vehicle_model)) },
                    isError = modelError,
                    supportingText =
                        if (modelError) {
                            { Text(stringResource(R.string.field_vehicle_model_empty)) }
                        } else {
                            null
                        },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    // Both blanks are flagged at once, so one tap shows everything to fix.
                    makeError = make.isBlank()
                    modelError = model.isBlank()
                    if (!makeError && !modelError) {
                        onConfirm(name.trim(), make.trim(), model.trim())
                    }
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

@Preview(showBackground = true)
@Composable
private fun AddVehicleDialogPreview() {
    CarCareHelperTheme {
        AddVehicleDialog(
            onDismiss = {},
            onConfirm = { _, _, _ -> },
        )
    }
}
