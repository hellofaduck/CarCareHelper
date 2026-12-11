package com.carcarehelper.app.ui.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.repository.TireSetParams
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * The tire set form in both shapes of [TireSetFormMode]. Brand and season are
 * required. A new set starts in AWAITING — use the card's "Install" action to
 * mount it and log the swap. An edited set keeps its identity, lifecycle
 * points and status; only the fields the form shows change.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TireSetFormDialog(
    vehicleId: Long,
    mode: TireSetFormMode,
    onDismiss: () -> Unit,
    onSave: (TireSetParams) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = remember(mode) { TireSetFormState(mode.initialParams(vehicleId)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            Text(
                stringResource(
                    when (mode) {
                        TireSetFormMode.New -> R.string.tire_form_title
                        is TireSetFormMode.Edit -> R.string.tire_form_edit_title
                    },
                ),
            )
        },
        text = { TireSetFormFields(state = state) },
        confirmButton = {
            TextButton(
                onClick = {
                    if (state.brand.isBlank()) {
                        state.showBrandError = true
                    } else {
                        onSave(state.toParams())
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

/** Editable state of [TireSetFormDialog]; hoisted so the dialog stays testable and small. */
private class TireSetFormState(
    /** The row being edited: its id, status and lifecycle points survive the save. */
    private val initial: TireSetParams,
) {
    var brand by mutableStateOf(initial.brand)
    var model by mutableStateOf(initial.model.orEmpty())
    var size by mutableStateOf(initial.size.orEmpty())
    var season by mutableStateOf(initial.season)
    var notes by mutableStateOf(initial.notes.orEmpty())
    var showBrandError by mutableStateOf(false)

    fun toParams(): TireSetParams =
        initial.copy(
            brand = brand.trim(),
            model = model.trim().ifBlank { null },
            size = size.trim().ifBlank { null },
            season = season,
            notes = notes.trim().ifBlank { null },
        )
}

@Composable
private fun TireSetFormFields(
    state: TireSetFormState,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.imePadding().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = state.brand,
            onValueChange = {
                state.brand = it
                state.showBrandError = false
            },
            label = { Text(stringResource(R.string.field_tire_brand)) },
            isError = state.showBrandError,
            supportingText =
                if (state.showBrandError) {
                    { Text(stringResource(R.string.field_tire_brand_empty)) }
                } else {
                    null
                },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.model,
            onValueChange = { state.model = it },
            label = { Text(stringResource(R.string.field_tire_model)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.size,
            onValueChange = { state.size = it },
            label = { Text(stringResource(R.string.field_tire_size)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SeasonDropdown(season = state.season, onSeasonChange = { state.season = it })
        OutlinedTextField(
            value = state.notes,
            onValueChange = { state.notes = it },
            label = { Text(stringResource(R.string.field_notes)) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeasonDropdown(
    season: TireSeason,
    onSeasonChange: (TireSeason) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = seasonLabel(season),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.field_tire_season)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            singleLine = true,
            modifier =
                Modifier
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            TireSeason.entries.forEach { entry ->
                DropdownMenuItem(
                    text = { Text(seasonLabel(entry)) },
                    onClick = {
                        onSeasonChange(entry)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TireSetFormDialogNewPreview() {
    CarCareHelperTheme {
        TireSetFormDialog(
            vehicleId = 1L,
            mode = TireSetFormMode.New,
            onDismiss = {},
            onSave = {},
            modifier = Modifier.width(360.dp),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun TireSetFormDialogEditPreview() {
    val tireSet =
        TireSetEntity(
            id = 3L,
            vehicleId = 1L,
            brand = "Nokian",
            model = "Hakkapeliitta R3",
            size = "205/55 R16",
            season = TireSeason.WINTER,
            status = TireSetStatus.INSTALLED,
            installedEpochDay = 20_000,
            installedKm = 100_000,
            notes = "Studs worn on the front axle",
        )
    CarCareHelperTheme {
        TireSetFormDialog(
            vehicleId = 1L,
            mode = TireSetFormMode.Edit(tireSet),
            onDismiss = {},
            onSave = {},
            modifier = Modifier.width(360.dp),
        )
    }
}
