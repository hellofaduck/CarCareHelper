package com.carcarehelper.app.ui.plan

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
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
import com.carcarehelper.app.data.db.entity.TodoItemEntity

/**
 * One active to-do: a checkbox and the title, nothing else — no date, no note
 * preview, no icons. The note is only ever visible in the form dialog (the
 * row's tap target); ticking the checkbox archives the row with today's date.
 */
@Composable
internal fun TodoRow(
    item: TodoItemEntity,
    onToggle: (Boolean) -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    checked: Boolean = false,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onToggle)
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * The completed to-dos, behind a collapsed header — completing keeps the row
 * (with its completion date), so it stays reachable here: the checkbox puts
 * it back on the active list, the delete icon removes it for good. Like the
 * hidden reminders and the cancelled plans, the section stays collapsed
 * across recompositions and navigation (rememberSaveable).
 */
@Composable
internal fun TodoArchiveSection(
    items: List<TodoItemEntity>,
    onUnarchive: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth()) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.todo_archive_title),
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
                ArchivedTodoRow(
                    item = item,
                    onUnarchive = { onUnarchive(item.id) },
                    onDelete = { onDelete(item.id) },
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/**
 * One archived to-do, in muted colors: the ticked checkbox is the way back to
 * the active list, the trailing delete icon removes the row outright — the
 * same affordance the cancelled plans carry.
 */
@Composable
private fun ArchivedTodoRow(
    item: TodoItemEntity,
    onUnarchive: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = true, onCheckedChange = { onUnarchive() })
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
