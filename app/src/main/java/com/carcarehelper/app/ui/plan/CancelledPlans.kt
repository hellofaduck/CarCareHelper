package com.carcarehelper.app.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity

/**
 * The plans the user cancelled, behind a collapsed header — cancel keeps the
 * row (CANCELLED status), so it stays reachable here and remains deletable.
 * The rows carry no live status on purpose: a cancelled plan is off, its due
 * point is moot — no badge, no countdown (iOS parity,
 * PlanLogic.cancelledRows). Like the hidden reminders, the section stays
 * collapsed across recompositions and navigation (rememberSaveable).
 */
@Composable
internal fun CancelledPlansSection(
    items: List<PlannedMaintenanceEntity>,
    onDelete: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth()) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.plan_cancelled_title, items.size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                // The button text carries the meaning; the arrow is decoration.
                contentDescription = null,
            )
        }
        if (expanded) {
            items.forEach { item ->
                CancelledPlanRow(
                    item = item,
                    onDelete = { onDelete(item.id) },
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/**
 * One cancelled plan: title, due line and trimmed notes in muted colors, with
 * the same delete affordance the open cards carry — it routes through the
 * tab's delete confirmation before the row is removed for good.
 */
@Composable
private fun CancelledPlanRow(
    item: PlannedMaintenanceEntity,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                planDueLine(item.dueEpochDay, item.dueKm)?.let { dueLine ->
                    Text(
                        text = dueLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                item.notes?.trim()?.takeIf { it.isNotEmpty() }?.let { notes ->
                    Text(
                        text = notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.plan_delete_cd),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
