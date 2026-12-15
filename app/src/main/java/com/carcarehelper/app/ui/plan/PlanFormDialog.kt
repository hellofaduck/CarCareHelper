package com.carcarehelper.app.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.ui.parts.OptionalDateField
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.time.LocalDate

/** Editable state of [PlanFormDialog]; hoisted so the dialog stays small. */
private class PlanFormState(
    editing: PlannedMaintenanceEntity?,
) {
    /** The row being edited, or 0 while a new plan is being created. */
    private val editingId = editing?.id ?: 0L

    var title by mutableStateOf(editing?.title.orEmpty())
    var selectedPresetId by mutableStateOf(editing?.presetId)

    /** The optional due date: the checkbox arms it, unchecking clears it. */
    var hasDueDate by mutableStateOf(editing?.dueEpochDay != null)
    var dueDate by mutableStateOf(editing?.dueEpochDay?.let(LocalDate::ofEpochDay) ?: LocalDate.now())
    var dueKmText by mutableStateOf(editing?.dueKm?.toString().orEmpty())
    var notes by mutableStateOf(editing?.notes.orEmpty())
    var titleError by mutableStateOf(false)
    var dueKmError by mutableStateOf(false)

    /** The entered plan, or null — with the offending fields flagged — while it has errors. */
    fun input(): PlanFormInput? {
        val parsedDueKm = dueKmText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
        titleError = title.isBlank()
        dueKmError = dueKmText.isNotBlank() && parsedDueKm == null
        if (titleError || dueKmError) return null
        return PlanFormInput(
            id = editingId,
            title = title.trim(),
            presetId = selectedPresetId,
            dueEpochDay = dueDate.takeIf { hasDueDate }?.toEpochDay(),
            dueKm = parsedDueKm,
            notes = notes.trim().ifBlank { null },
        )
    }
}

/**
 * Creates or edits a maintenance plan item: title is required, the target is
 * a due date and/or a due odometer value, optionally linked to a service
 * preset. A selected preset gains an "edit preset" action, which is also the
 * only path to editing/deleting existing presets.
 */
@Composable
internal fun PlanFormDialog(
    presets: List<ServicePresetEntity>,
    callbacks: PlanFormCallbacks,
    /** The row being edited; null opens the form for a new plan. */
    editing: PlannedMaintenanceEntity? = null,
) {
    val state = remember(editing) { PlanFormState(editing) }
    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        title = {
            Text(stringResource(if (editing != null) R.string.plan_form_edit_title else R.string.plan_form_title))
        },
        text = { PlanFormFields(state = state, presets = presets, callbacks = callbacks) },
        confirmButton = {
            TextButton(onClick = { state.input()?.let(callbacks.onSave) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks.onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun PlanFormFields(
    state: PlanFormState,
    presets: List<ServicePresetEntity>,
    callbacks: PlanFormCallbacks,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = state.title,
            onValueChange = {
                state.title = it
                state.titleError = false
            },
            label = { Text(stringResource(R.string.plan_field_title)) },
            isError = state.titleError,
            supportingText =
                if (state.titleError) {
                    { Text(stringResource(R.string.plan_field_title_empty)) }
                } else {
                    null
                },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        PresetPickerField(
            presets = presets,
            selectedPresetId = state.selectedPresetId,
            onSelectedPresetChange = { state.selectedPresetId = it },
            onRequestNewPreset = callbacks.onRequestNewPreset,
            onRequestEditPreset = callbacks.onRequestEditPreset,
        )
        // The optional due date — the checkbox arms it (Android mirror of the
        // iOS toggle-armed DatePicker); an unarmed date saves nothing.
        OptionalDateField(
            armed = state.hasDueDate,
            onArmedChange = { state.hasDueDate = it },
            value = state.dueDate,
            onValueChange = { state.dueDate = it },
            label = stringResource(R.string.plan_field_due_date),
        )
        OutlinedTextField(
            value = state.dueKmText,
            onValueChange = {
                state.dueKmText = it
                state.dueKmError = false
            },
            label = { Text(stringResource(R.string.plan_field_due_km)) },
            isError = state.dueKmError,
            supportingText =
                if (state.dueKmError) {
                    { Text(stringResource(R.string.plan_field_number_invalid)) }
                } else {
                    null
                },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.notes,
            onValueChange = { state.notes = it },
            label = { Text(stringResource(R.string.plan_field_notes)) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Dropdown of known presets plus "no preset" and "new preset…" entries; a
 * selected preset gains an "edit preset" action (the path to editing or
 * deleting existing presets).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PresetPickerField(
    presets: List<ServicePresetEntity>,
    selectedPresetId: Long?,
    onSelectedPresetChange: (Long?) -> Unit,
    onRequestNewPreset: () -> Unit,
    onRequestEditPreset: (ServicePresetEntity) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var presetMenuExpanded by remember { mutableStateOf(false) }
    val selectedPreset = presets.firstOrNull { it.id == selectedPresetId }

    Column(modifier = modifier) {
        ExposedDropdownMenuBox(
            expanded = presetMenuExpanded,
            onExpandedChange = { presetMenuExpanded = it },
        ) {
            OutlinedTextField(
                value = selectedPreset?.name ?: stringResource(R.string.plan_preset_none),
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource(R.string.plan_field_preset)) },
                trailingIcon = {
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = presetMenuExpanded)
                },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            )
            DropdownMenu(
                expanded = presetMenuExpanded,
                onDismissRequest = { presetMenuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.plan_preset_none)) },
                    onClick = {
                        onSelectedPresetChange(null)
                        presetMenuExpanded = false
                    },
                )
                presets.forEach { preset ->
                    DropdownMenuItem(
                        text = { Text(preset.name) },
                        onClick = {
                            onSelectedPresetChange(preset.id)
                            presetMenuExpanded = false
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.plan_preset_add_new)) },
                    onClick = {
                        presetMenuExpanded = false
                        onRequestNewPreset()
                    },
                )
            }
        }
        if (selectedPreset != null) {
            TextButton(
                onClick = { onRequestEditPreset(selectedPreset) },
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(R.string.plan_preset_edit))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PlanFormDialogPreview() {
    CarCareHelperTheme {
        PlanFormDialog(
            presets =
                listOf(
                    ServicePresetEntity(id = 1L, name = "Гараж на Садовой", contact = "+7 900 000-00-00"),
                ),
            callbacks = PlanFormCallbacks(onDismiss = {}, onSave = {}),
        )
    }
}
