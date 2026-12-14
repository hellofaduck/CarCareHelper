package com.carcarehelper.app.ui.timeline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.OperationItemKind
import com.carcarehelper.app.ui.parts.NumberField
import com.carcarehelper.app.ui.shell.LocalCurrencySymbol

/** Placeholder for a table sum that has no costs behind it. */
private const val NO_COST_DASH = "—"

/** Width of a table row's cost cell; enough for the "Cost, <symbol>" label. */
private val COST_CELL_WIDTH = 120.dp

/**
 * The works/parts table: two parallel sections — works and parts as separate
 * entities, each with its own rows, its own "Add …" action and its own running
 * sum. Rows are plain [Column] children (the form owns the single scrollable),
 * so the table shares the column's IME padding.
 */
@Composable
internal fun OperationItemsTable(
    rows: List<OperationItemRow>,
    worksCost: Long?,
    partsCost: Long?,
    onAddRow: (OperationItemKind) -> Unit,
    onRemoveRow: (OperationItemRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OperationItemsSection(
            title = stringResource(R.string.operation_section_works),
            addLabel = stringResource(R.string.operation_table_add_work),
            sum = worksCost,
            rows = rows.filter { row -> row.kind == OperationItemKind.WORK },
            onAddRow = { onAddRow(OperationItemKind.WORK) },
            onRemoveRow = onRemoveRow,
        )
        OperationItemsSection(
            title = stringResource(R.string.operation_section_parts),
            addLabel = stringResource(R.string.operation_table_add_part),
            sum = partsCost,
            rows = rows.filter { row -> row.kind == OperationItemKind.PART },
            onAddRow = { onAddRow(OperationItemKind.PART) },
            onRemoveRow = onRemoveRow,
        )
    }
}

/** One entity's slice of the table: titled header with its sum, rows, add action. */
@Composable
private fun OperationItemsSection(
    title: String,
    addLabel: String,
    sum: Long?,
    rows: List<OperationItemRow>,
    onAddRow: () -> Unit,
    onRemoveRow: (OperationItemRow) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.weight(1f))
            Text(
                text = sum?.let { cost -> costText(cost) } ?: NO_COST_DASH,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        rows.forEach { row ->
            OperationItemRowFields(row = row, onRemove = { onRemoveRow(row) })
        }
        TextButton(onClick = onAddRow) {
            Text(addLabel)
        }
    }
}

/**
 * One table row: name + cost cells with a delete action at the end — the kind
 * comes from the section the row lives in, not from a per-row picker.
 */
@Composable
private fun OperationItemRowFields(
    row: OperationItemRow,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = row.name,
            onValueChange = { row.name = it },
            label = { Text(stringResource(R.string.field_part_name)) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        NumberField(
            value = row.costText,
            onValueChange = { row.costText = it },
            label = stringResource(R.string.operation_item_cost, LocalCurrencySymbol.current),
            modifier =
                Modifier
                    .padding(start = 8.dp)
                    .width(COST_CELL_WIDTH),
        )
        IconButton(onClick = onRemove) {
            Icon(
                imageVector = Icons.Outlined.Delete,
                contentDescription = stringResource(R.string.operation_table_delete_row_cd),
                tint = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** Confirmation for leaving the table mode; nothing happens before "Remove". */
@Composable
internal fun RemoveTableConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.operation_table_remove_title)) },
        text = {
            Text(
                text = stringResource(R.string.operation_table_remove_text),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.operation_table_remove_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/**
 * Toggles table mode for [state]: the tonal button between the details field
 * and the cost area. Enabling reveals the table (seeded from the aggregate
 * fields on a fresh form, loaded rows on an edited one); removing asks first,
 * then flows the sums back into those fields.
 */
@Composable
internal fun OperationCostSection(
    state: OperationFormState,
    modifier: Modifier = Modifier,
) {
    var showRemoveTableConfirm by remember { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(
            onClick = { if (state.tableMode) showRemoveTableConfirm = true else state.enableTable() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(
                    if (state.tableMode) R.string.operation_table_remove else R.string.operation_table_enable,
                ),
            )
        }
        if (state.tableMode) {
            OperationItemsTable(
                rows = state.itemRows,
                worksCost = state.laborCost,
                partsCost = state.partsCost,
                onAddRow = state::addRow,
                onRemoveRow = state::removeRow,
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(
                    value = state.partsCostText,
                    onValueChange = { state.partsCostText = it },
                    label = stringResource(R.string.field_parts_cost, LocalCurrencySymbol.current),
                    modifier = Modifier.weight(1f),
                )
                NumberField(
                    value = state.laborCostText,
                    onValueChange = { state.laborCostText = it },
                    label = stringResource(R.string.field_labor_cost, LocalCurrencySymbol.current),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (showRemoveTableConfirm) {
        RemoveTableConfirmDialog(
            onDismiss = { showRemoveTableConfirm = false },
            onConfirm = {
                showRemoveTableConfirm = false
                state.disableTable()
            },
        )
    }
}
