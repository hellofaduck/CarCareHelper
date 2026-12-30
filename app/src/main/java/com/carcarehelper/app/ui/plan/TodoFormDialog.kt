package com.carcarehelper.app.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.TodoItemEntity
import com.carcarehelper.app.ui.parts.OptionalDateField
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.time.LocalDate

/** Editable state of [TodoFormDialog]; hoisted so the dialog stays small. */
private class TodoFormState(
    editing: TodoItemEntity?,
) {
    /** The row being edited, or 0 while a new task is being created. */
    private val editingId = editing?.id ?: 0L

    var title by mutableStateOf(editing?.title.orEmpty())
    var note by mutableStateOf(editing?.note.orEmpty())

    /** The optional due date: the checkbox arms it, unchecking clears it. */
    var hasDueDate by mutableStateOf(editing?.dueAtEpochDay != null)
    var dueDate by mutableStateOf(editing?.dueAtEpochDay?.let(LocalDate::ofEpochDay) ?: LocalDate.now())

    /** The reminder lead in minutes; null = no reminder. Lives only while a due date is set. */
    var remindBeforeMinutes by mutableStateOf(editing?.remindBeforeMinutes)

    /** The entered task, or null while the title is blank (Save is disabled then anyway). */
    fun input(): TodoFormInput? {
        val trimmedTitle = title.trim().takeIf { it.isNotEmpty() } ?: return null
        return TodoFormInput(
            id = editingId,
            title = trimmedTitle,
            note = note.trim().ifBlank { null },
            dueAtEpochDay = dueDate.takeIf { hasDueDate }?.toEpochDay(),
            remindBeforeMinutes = remindBeforeMinutes.takeIf { hasDueDate },
        )
    }
}

/**
 * The reminder-lead choices of [TodoFormDialog]; [minutes] == null is the
 * "off" entry. Fixed on purpose (12 h … 1 week) — the same buckets the
 * notification precision wake-up supports (see ReminderScheduler).
 */
private data class TodoLeadOption(
    val labelRes: Int,
    val minutes: Int?,
)

private val TODO_LEAD_OPTIONS =
    listOf(
        TodoLeadOption(R.string.todo_remind_off, null),
        TodoLeadOption(R.string.todo_remind_12h, 720),
        TodoLeadOption(R.string.todo_remind_1d, 1440),
        TodoLeadOption(R.string.todo_remind_2d, 2880),
        TodoLeadOption(R.string.todo_remind_3d, 4320),
        TodoLeadOption(R.string.todo_remind_7d, 10080),
    )

/**
 * Creates or edits a personal to-do: a title, an optional note (the note lives
 * HERE and is never shown in the list — the form doubles as the note view),
 * an optional due date and — only once a date is set — a reminder lead.
 * Clearing the date resets the lead to off.
 */
@Composable
internal fun TodoFormDialog(
    onDismiss: () -> Unit,
    onSave: (TodoFormInput) -> Unit,
    /** The row being edited; null opens the form for a new task. */
    editing: TodoItemEntity? = null,
) {
    val state = remember(editing) { TodoFormState(editing) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (editing != null) R.string.todo_form_title_edit else R.string.todo_form_title_new))
        },
        text = { TodoFormFields(state = state) },
        confirmButton = {
            TextButton(
                onClick = { state.input()?.let(onSave) },
                enabled = state.title.isNotBlank(),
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

@Composable
private fun TodoFormFields(
    state: TodoFormState,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = state.title,
            onValueChange = { state.title = it },
            label = { Text(stringResource(R.string.todo_field_title)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.note,
            onValueChange = { state.note = it },
            label = { Text(stringResource(R.string.todo_field_note)) },
            modifier = Modifier.fillMaxWidth(),
        )
        // The optional due date — the checkbox arms it (same toggle-armed
        // picker the plan form uses); an unarmed date saves nothing.
        OptionalDateField(
            armed = state.hasDueDate,
            onArmedChange = { armed ->
                state.hasDueDate = armed
                // No date — no reminder: the lead resets to off.
                if (!armed) state.remindBeforeMinutes = null
            },
            value = state.dueDate,
            onValueChange = { state.dueDate = it },
            label = stringResource(R.string.todo_field_due_date),
        )
        if (state.hasDueDate) {
            TodoLeadPickerField(
                selectedMinutes = state.remindBeforeMinutes,
                onSelectedMinutesChange = { state.remindBeforeMinutes = it },
            )
        }
    }
}

/** Dropdown of the fixed reminder-lead options; the off entry shows first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TodoLeadPickerField(
    selectedMinutes: Int?,
    onSelectedMinutesChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var leadMenuExpanded by remember { mutableStateOf(false) }
    val selectedOption = TODO_LEAD_OPTIONS.firstOrNull { it.minutes == selectedMinutes }

    ExposedDropdownMenuBox(
        expanded = leadMenuExpanded,
        onExpandedChange = { leadMenuExpanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = stringResource(selectedOption?.labelRes ?: R.string.todo_remind_off),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.todo_field_remind_before)) },
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(expanded = leadMenuExpanded)
            },
            singleLine = true,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        DropdownMenu(
            expanded = leadMenuExpanded,
            onDismissRequest = { leadMenuExpanded = false },
        ) {
            TODO_LEAD_OPTIONS.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(option.labelRes)) },
                    onClick = {
                        onSelectedMinutesChange(option.minutes)
                        leadMenuExpanded = false
                    },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TodoFormDialogPreview() {
    CarCareHelperTheme {
        TodoFormDialog(
            onDismiss = {},
            onSave = {},
            editing =
                TodoItemEntity(
                    id = 1L,
                    vehicleId = 1L,
                    title = "Купить зимние шины",
                    note = "Присмотреть к ноябрю",
                    dueAtEpochDay = LocalDate.of(2026, 11, 1).toEpochDay(),
                    remindBeforeMinutes = 1440,
                    createdAtEpochDay = LocalDate.of(2026, 9, 1).toEpochDay(),
                ),
        )
    }
}
