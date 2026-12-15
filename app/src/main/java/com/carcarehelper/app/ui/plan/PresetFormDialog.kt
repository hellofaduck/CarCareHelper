package com.carcarehelper.app.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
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
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.ui.parts.DeleteConfirmDialog
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * Creates or edits a service preset: name is required, contact, address,
 * typical work and a direct maps link are optional hints for later plan items
 * and the services tab. Editing an existing preset also offers a destructive
 * delete action next to Cancel — plans that reference the preset keep their
 * rows and their own title text (presetId is a nullable soft link).
 */
@Composable
internal fun PresetFormDialog(
    onDismiss: () -> Unit,
    onConfirm: (PresetFormInput) -> Unit,
    editing: ServicePresetEntity? = null,
    onDelete: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // Keyed on the editing id: reusing the dialog for another preset resets
    // the fields instead of showing stale values.
    var name by remember(editing?.id) { mutableStateOf(editing?.name ?: "") }
    var contact by remember(editing?.id) { mutableStateOf(editing?.contact ?: "") }
    var address by remember(editing?.id) { mutableStateOf(editing?.address ?: "") }
    var typicalWork by remember(editing?.id) { mutableStateOf(editing?.typicalWork ?: "") }
    var mapsUrl by remember(editing?.id) { mutableStateOf(editing?.mapsUrl ?: "") }
    var nameError by remember(editing?.id) { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = { Text(stringResource(R.string.plan_preset_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameError = false
                    },
                    label = { Text(stringResource(R.string.plan_preset_field_name)) },
                    isError = nameError,
                    supportingText =
                        if (nameError) {
                            { Text(stringResource(R.string.plan_preset_field_name_empty)) }
                        } else {
                            null
                        },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = contact,
                    onValueChange = { contact = it },
                    label = { Text(stringResource(R.string.plan_preset_field_contact)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text(stringResource(R.string.plan_preset_field_address)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = typicalWork,
                    onValueChange = { typicalWork = it },
                    label = { Text(stringResource(R.string.plan_preset_field_typical_work)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = mapsUrl,
                    onValueChange = { mapsUrl = it },
                    label = { Text(stringResource(R.string.services_field_maps_url)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.isBlank()) {
                        nameError = true
                    } else {
                        onConfirm(
                            PresetFormInput(
                                id = editing?.id ?: 0L,
                                name = name.trim(),
                                contact = contact.trim().ifBlank { null },
                                address = address.trim().ifBlank { null },
                                typicalWork = typicalWork.trim().ifBlank { null },
                                mapsUrl = mapsUrl.trim().ifBlank { null },
                            ),
                        )
                    }
                },
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            Row {
                if (editing != null) {
                    TextButton(
                        onClick = { showDeleteConfirm = true },
                        colors =
                            ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                    ) {
                        Text(stringResource(R.string.action_delete))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        },
    )

    if (showDeleteConfirm) {
        DeleteConfirmDialog(
            text = stringResource(R.string.delete_confirm_text_preset),
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                onDelete()
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetFormDialogPreview() {
    CarCareHelperTheme {
        PresetFormDialog(
            onDismiss = {},
            onConfirm = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetFormDialogEditPreview() {
    CarCareHelperTheme {
        PresetFormDialog(
            onDismiss = {},
            onConfirm = {},
            editing =
                ServicePresetEntity(
                    id = 1L,
                    name = "Гараж на Садовой",
                    contact = "+7 900 000-00-00",
                    typicalWork = "Замена масла",
                    mapsUrl = "https://yandex.ru/maps/?pt=30.3,59.9&z=16",
                ),
            onDelete = {},
        )
    }
}
