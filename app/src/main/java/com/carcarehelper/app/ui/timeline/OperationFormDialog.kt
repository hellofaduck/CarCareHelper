package com.carcarehelper.app.ui.timeline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.carcarehelper.app.R
import com.carcarehelper.app.core.odometer.OdometerPoint
import com.carcarehelper.app.core.odometer.OdometerStats
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationItemEntity
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.ui.parts.DateField
import com.carcarehelper.app.ui.parts.DeleteConfirmDialog
import com.carcarehelper.app.ui.parts.NumberField
import com.carcarehelper.app.ui.parts.RoutineServiceCheck
import com.carcarehelper.app.ui.shell.LocalCurrencySymbol

/**
 * Add/edit operation form shown as a full-screen dialog (a plain AlertDialog
 * cannot host this many fields comfortably). Total cost is auto-summed from
 * parts + labor when both are set, otherwise it is entered manually. The
 * optional "works and parts" table (see [OperationCostSection]) sits behind a
 * button and replaces the two aggregate cost fields with two sections — works
 * and parts as parallel entities, each with its own rows and sum — feeding the
 * same derivation. In edit mode the top bar also carries a delete action
 * (destructive, confirmed in a separate dialog) — Save/Cancel live in the top
 * bar, so Delete belongs there too instead of a floating button below the form.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OperationFormDialog(
    context: OperationFormContext,
    defaults: OperationFormDefaults,
    onDismiss: () -> Unit,
    actions: OperationFormActions,
    modifier: Modifier = Modifier,
) {
    val vehicleId = context.vehicleId
    val editing = context.editing
    val presets = context.presets

    val onSave = actions.onSave
    val onDelete = actions.onDelete
    val onLoadItems = actions.onLoadItems
    // Keyed on the editing id: reusing the dialog for another record resets
    // the form instead of showing stale field values.
    val editingId = editing?.id
    val loadedItems by produceState<List<OperationItemEntity>?>(
        initialValue =
            editingId?.let {
                null
            } ?: emptyList(),
        key1 = editingId,
    ) {
        if (editingId != null) value = onLoadItems(editingId)
    }
    // The edit target resolves its item rows first (one repository read), so
    // revealing the table shows them from the very first frame — the form
    // itself opens simple, the table behind its button.
    val initialItems = loadedItems ?: return

    val state = remember(editingId, initialItems) { OperationFormState(editing, defaults, initialItems) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    fun trySave() {
        if (state.title.isBlank()) {
            state.titleError = true
            return
        }
        onSave(state.toParams(vehicleId, editing?.id ?: 0L))
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            modifier = modifier,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            stringResource(
                                if (editing == null) {
                                    R.string.operation_form_new_title
                                } else {
                                    R.string.operation_form_edit_title
                                },
                            ),
                        )
                    },
                    navigationIcon = {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.action_cancel))
                        }
                    },
                    actions = {
                        if (editing != null) {
                            IconButton(onClick = { showDeleteConfirm = true }) {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = stringResource(R.string.operation_delete_cd),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        TextButton(onClick = ::trySave) {
                            Text(stringResource(R.string.action_save))
                        }
                    },
                )
            },
        ) { innerPadding ->
            OperationFormFields(
                state = state,
                odometerPoints = defaults.odometerPoints,
                presets = presets,
                modifier = Modifier.padding(innerPadding),
            )
        }
    }

    if (showDeleteConfirm) {
        DeleteConfirmDialog(
            text = stringResource(R.string.delete_confirm_text_operation),
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                onDelete()
            },
        )
    }
}

@Composable
private fun OperationFormFields(
    state: OperationFormState,
    odometerPoints: List<OdometerPoint>,
    presets: List<ServicePresetEntity>,
    modifier: Modifier = Modifier,
) {
    val odometerKm = state.odometerKm
    val belowLast = odometerKm != null && !OdometerStats.isValidNewEntry(odometerPoints, odometerKm)
    val derivedTotal = state.derivedTotal

    Column(
        modifier =
            modifier
                .fillMaxSize()
                // Keep the scrollable area above the IME so lower fields stay
                // reachable (focused fields are then scrolled into view).
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CategoryDropdown(category = state.category, onCategoryChange = { state.category = it })
        // The «ТО» flag sits with the category — it types the record, and the
        // hint tells what saving it will do to the routine parts' baselines.
        RoutineServiceCheck(
            checked = state.isMaintenance,
            onCheckedChange = { state.isMaintenance = it },
            label = stringResource(R.string.maintenance_routine_label),
            supportingText = stringResource(R.string.operation_routine_service_hint),
        )
        DateField(
            value = state.date,
            onValueChange = { state.date = it },
            label = stringResource(R.string.field_date),
        )
        OutlinedTextField(
            value = state.title,
            onValueChange = {
                state.title = it
                state.titleError = false
            },
            label = { Text(stringResource(R.string.field_operation_title)) },
            isError = state.titleError,
            supportingText =
                if (state.titleError) {
                    { Text(stringResource(R.string.field_operation_title_empty)) }
                } else {
                    null
                },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        NumberField(
            value = state.odometerText,
            onValueChange = { state.odometerText = it },
            label = stringResource(R.string.field_operation_odometer),
            modifier = Modifier.fillMaxWidth(),
        )
        if (belowLast) {
            Text(
                text = stringResource(R.string.operation_odometer_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        OutlinedTextField(
            value = state.details,
            onValueChange = { state.details = it },
            label = { Text(stringResource(R.string.field_operation_details)) },
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        // The details field stays in both modes: it is the free-form notes
        // blob, not the table's data source.
        OperationCostSection(state = state)
        NumberField(
            value = derivedTotal?.toString() ?: state.totalCostText,
            onValueChange = { state.totalCostText = it },
            label = stringResource(R.string.field_total_cost, LocalCurrencySymbol.current),
            modifier = Modifier.fillMaxWidth(),
        )
        if (derivedTotal != null) {
            Text(
                text = stringResource(R.string.total_cost_auto),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        PlaceDropdown(
            value = state.place,
            onValueChange = { state.place = it },
            presets = presets,
        )
        OutlinedTextField(
            value = state.comment,
            onValueChange = { state.comment = it },
            label = { Text(stringResource(R.string.field_comment)) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * The operation's place: free text first, with the service presets as quick
 * picks when any exist (a pick inserts the exact preset name, which is what
 * the Services tab matches against). Without presets it degrades to the plain
 * place field — no picker around a text field nobody can fill.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaceDropdown(
    value: String,
    onValueChange: (String) -> Unit,
    presets: List<ServicePresetEntity>,
    modifier: Modifier = Modifier,
) {
    if (presets.isEmpty()) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(stringResource(R.string.field_place)) },
            singleLine = true,
            modifier = modifier.fillMaxWidth(),
        )
        return
    }
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(stringResource(R.string.field_place)) },
            singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier =
                Modifier
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
                    .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            presets.forEach { preset ->
                DropdownMenuItem(
                    text = { Text(preset.name) },
                    onClick = {
                        onValueChange(preset.name)
                        expanded = false
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryDropdown(
    category: OperationCategory,
    onCategoryChange: (OperationCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = categoryLabel(category),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.field_category)) },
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
            OperationCategory.entries.forEach { entry ->
                DropdownMenuItem(
                    text = { Text(categoryLabel(entry)) },
                    onClick = {
                        onCategoryChange(entry)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun categoryLabel(category: OperationCategory): String =
    when (category) {
        OperationCategory.MAINTENANCE -> stringResource(R.string.category_maintenance)
        OperationCategory.REPAIR -> stringResource(R.string.category_repair)
        OperationCategory.TUNING -> stringResource(R.string.category_tuning)
        OperationCategory.TIRE_SERVICE -> stringResource(R.string.category_tire_service)
        OperationCategory.PART -> stringResource(R.string.category_part)
        OperationCategory.OTHER -> stringResource(R.string.category_other)
    }
