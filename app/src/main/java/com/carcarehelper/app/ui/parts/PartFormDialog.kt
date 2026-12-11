package com.carcarehelper.app.ui.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.time.LocalDate

/** Editable state of [PartFormDialog]; hoisted so the dialog stays testable and small. */
private class PartFormState(
    /** The row being edited: its id, status and links survive the save. */
    private val initial: PartParams,
) {
    var name by mutableStateOf(initial.name)
    var tag by mutableStateOf(initial.tag.orEmpty())
    var intervalKmText by mutableStateOf(initial.intervalKm?.toString().orEmpty())
    var intervalMonthsText by mutableStateOf(initial.intervalMonths?.toString().orEmpty())
    var installDate by mutableStateOf(LocalDate.ofEpochDay(initial.installedEpochDay.coerceAtLeast(0)))
    var installOdometerText by mutableStateOf(initial.installedKm?.toString().orEmpty())
    var notes by mutableStateOf(initial.notes.orEmpty())

    /** «Часть ТО»: a «ТО» timeline event restarts this part's wear baseline. */
    var isRoutineService by mutableStateOf(initial.isRoutineService)

    // Only a part that already came off has a removal point; one that never
    // got a date starts at the install date so it can be corrected.
    var removalDate by mutableStateOf(initial.removedEpochDay?.let(LocalDate::ofEpochDay) ?: installDate)
    var removalOdometerText by mutableStateOf(initial.removedKm?.toString().orEmpty())
    var showErrors by mutableStateOf(false)

    val archived: Boolean get() = initial.status != PartStatus.ACTIVE

    val nameBlank: Boolean get() = name.isBlank()
    val intervalKmInvalid: Boolean get() = isInvalidPositiveInterval(intervalKmText)
    val intervalMonthsInvalid: Boolean get() = isInvalidPositiveInterval(intervalMonthsText)
    val installOdometerInvalid: Boolean
        get() = installOdometerText.isNotBlank() && installOdometerText.toIntOrNull() == null
    val removalOdometerInvalid: Boolean
        get() = removalOdometerText.isNotBlank() && removalOdometerText.toIntOrNull() == null

    val hasErrors: Boolean
        get() =
            nameBlank ||
                intervalKmInvalid ||
                intervalMonthsInvalid ||
                installOdometerInvalid ||
                removalOdometerInvalid

    fun toParams(vehicleId: Long): PartParams =
        initial.copy(
            vehicleId = vehicleId,
            name = name.trim(),
            tag = tag.trim().ifBlank { null },
            installedEpochDay = installDate.toEpochDay(),
            installedKm = installOdometerText.toIntOrNull(),
            intervalKm = intervalKmText.toIntOrNull()?.takeIf { it > 0 },
            intervalMonths = intervalMonthsText.toIntOrNull()?.takeIf { it > 0 },
            notes = notes.trim().ifBlank { null },
            removedEpochDay = if (archived) removalDate.toEpochDay() else null,
            removedKm = if (archived) removalOdometerText.toIntOrNull() else null,
            isRoutineService = isRoutineService,
        )
}

/**
 * The part form in three shapes, one per [PartFormMode]. A new part needs a
 * name; interval km and interval months are both optional (a part with
 * neither is simply untracked), but when present they must be positive. An
 * installed part edits every field; an archived one also its removal date and
 * odometer. The replacement form is prefilled from the part it follows and
 * can be skipped — the removed part is already in the archive by then.
 */
@Composable
internal fun PartFormDialog(
    vehicleId: Long,
    defaultOdometerKm: Int?,
    mode: PartFormMode,
    onDismiss: () -> Unit,
    onSave: (PartParams) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = remember(mode) { PartFormState(mode.initialParams(vehicleId, defaultOdometerKm, LocalDate.now())) }
    val replacement = mode is PartFormMode.Replacement

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            Text(
                stringResource(
                    when (mode) {
                        PartFormMode.New -> R.string.part_form_title
                        is PartFormMode.Edit -> R.string.part_form_edit_title
                        is PartFormMode.Replacement -> R.string.part_form_replacement_title
                    },
                ),
            )
        },
        text = { PartFormFields(state = state, showReplacementHint = replacement) },
        confirmButton = {
            TextButton(
                onClick = {
                    if (state.hasErrors) {
                        state.showErrors = true
                    } else {
                        onSave(state.toParams(vehicleId))
                    }
                },
            ) {
                Text(stringResource(if (replacement) R.string.action_install else R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(if (replacement) R.string.action_skip else R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun PartFormFields(
    state: PartFormState,
    showReplacementHint: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.imePadding().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showReplacementHint) {
            Text(
                text = stringResource(R.string.part_form_replacement_text),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        NameField(state = state)
        OutlinedTextField(
            value = state.tag,
            onValueChange = { state.tag = it },
            label = { Text(stringResource(R.string.field_part_tag)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        NumberField(
            value = state.intervalKmText,
            onValueChange = { state.intervalKmText = it },
            label = stringResource(R.string.field_interval_km),
            errorText =
                if (state.showErrors && state.intervalKmInvalid) {
                    stringResource(R.string.field_interval_positive)
                } else {
                    null
                },
            modifier = Modifier.fillMaxWidth(),
        )
        NumberField(
            value = state.intervalMonthsText,
            onValueChange = { state.intervalMonthsText = it },
            label = stringResource(R.string.field_interval_months),
            errorText =
                if (state.showErrors && state.intervalMonthsInvalid) {
                    stringResource(R.string.field_interval_positive)
                } else {
                    null
                },
            modifier = Modifier.fillMaxWidth(),
        )
        RoutineServiceCheck(
            checked = state.isRoutineService,
            onCheckedChange = { state.isRoutineService = it },
        )
        DateField(
            value = state.installDate,
            onValueChange = { state.installDate = it },
            label = stringResource(R.string.field_install_date),
        )
        NumberField(
            value = state.installOdometerText,
            onValueChange = { state.installOdometerText = it },
            label = stringResource(R.string.field_install_odometer),
            errorText =
                if (state.showErrors && state.installOdometerInvalid) {
                    stringResource(R.string.field_number_invalid)
                } else {
                    null
                },
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.archived) {
            RemovalFields(state = state)
        }
        OutlinedTextField(
            value = state.notes,
            onValueChange = { state.notes = it },
            label = { Text(stringResource(R.string.field_notes)) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The required name; everything else about the part is optional. */
@Composable
private fun NameField(state: PartFormState) {
    OutlinedTextField(
        value = state.name,
        onValueChange = { state.name = it },
        label = { Text(stringResource(R.string.field_part_name)) },
        isError = state.showErrors && state.nameBlank,
        supportingText =
            if (state.showErrors && state.nameBlank) {
                { Text(stringResource(R.string.field_part_name_empty)) }
            } else {
                null
            },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** When and at what odometer a part that already came off was taken down. */
@Composable
private fun RemovalFields(state: PartFormState) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DateField(
            value = state.removalDate,
            onValueChange = { state.removalDate = it },
            label = stringResource(R.string.field_removal_date),
        )
        NumberField(
            value = state.removalOdometerText,
            onValueChange = { state.removalOdometerText = it },
            label = stringResource(R.string.field_removal_odometer),
            errorText =
                if (state.showErrors && state.removalOdometerInvalid) {
                    stringResource(R.string.field_number_invalid)
                } else {
                    null
                },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** A non-blank interval must parse to a positive number. */
private fun isInvalidPositiveInterval(text: String): Boolean {
    val value = text.toIntOrNull()
    return text.isNotBlank() && value != null && value <= 0
}

@Preview(showBackground = true)
@Composable
private fun PartFormDialogNewPreview() {
    CarCareHelperTheme {
        PartFormDialog(
            vehicleId = 1L,
            defaultOdometerKm = 120_000,
            mode = PartFormMode.New,
            onDismiss = {},
            onSave = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PartFormDialogEditPreview() {
    val part =
        PartEntity(
            id = 5L,
            vehicleId = 1L,
            name = "Front brake pads",
            tag = "brakes",
            installedEpochDay = 19_400,
            installedKm = 90_000,
            intervalKm = 20_000,
            status = PartStatus.ACTIVE,
        )
    CarCareHelperTheme {
        PartFormDialog(
            vehicleId = 1L,
            defaultOdometerKm = 120_000,
            mode = PartFormMode.Edit(part),
            onDismiss = {},
            onSave = {},
        )
    }
}
