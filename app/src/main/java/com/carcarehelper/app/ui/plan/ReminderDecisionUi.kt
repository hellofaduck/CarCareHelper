package com.carcarehelper.app.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.core.wear.WearThreshold
import com.carcarehelper.app.ui.timeline.formatEpochDay
import java.time.LocalDate

/**
 * The reminders the user dismissed or snoozed, behind a collapsed header.
 * They are listed with a «Вернуть» action, so nothing is lost for good, and
 * the hint says when they would have come back on their own.
 */
@Composable
internal fun HiddenReminders(
    reminders: List<Reminder>,
    insuranceDisplayName: @Composable (Reminder) -> String?,
    onRestore: (Reminder) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth()) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.plan_hidden_title, reminders.size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = stringResource(R.string.plan_hidden_toggle_cd),
            )
        }
        if (expanded) {
            Text(
                text = stringResource(R.string.plan_hidden_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            reminders.forEach { reminder ->
                HiddenReminderCard(
                    reminder = reminder,
                    insuranceDisplayName = insuranceDisplayName(reminder),
                    onRestore = { onRestore(reminder) },
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/** One silenced reminder, in muted colors, with the way back. */
@Composable
private fun HiddenReminderCard(
    reminder: Reminder,
    insuranceDisplayName: String?,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = insuranceDisplayName ?: reminder.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // What the reminder was about, in muted text: the wear bucket of a
                // part or the end date of a policy.
                val detail =
                    when {
                        reminder.threshold != null ->
                            stringResource(
                                when (reminder.threshold) {
                                    WearThreshold.CRITICAL -> R.string.plan_wear_critical
                                    WearThreshold.OVERDUE -> R.string.plan_wear_overdue
                                    else -> R.string.plan_wear_soon
                                },
                            )
                        else ->
                            stringResource(
                                R.string.insurance_valid_until,
                                formatEpochDay(
                                    reminder.dueAtEpochDay ?: 0L,
                                ),
                            )
                    }
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onRestore) {
                Text(stringResource(R.string.plan_action_restore))
            }
        }
    }
}

/**
 * «Отложить…»: a calendar to pick the day the reminder stays quiet until
 * (inclusive). Days before tomorrow cannot be chosen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderSnoozeDialog(
    reminderName: String,
    onDismiss: () -> Unit,
    onConfirm: (untilEpochDay: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tomorrowStart = remember { LocalDate.now().plusDays(1).toEpochDay() * MILLIS_PER_DAY }
    val pickerState =
        rememberDatePickerState(
            initialSelectedDateMillis = tomorrowStart,
            // Only the days ahead can be chosen.
            selectableDates =
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis >= tomorrowStart
                },
        )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        confirmButton = {
            TextButton(
                onClick = {
                    pickerState.selectedDateMillis?.let { millis -> onConfirm(millis / MILLIS_PER_DAY) }
                },
            ) {
                Text(stringResource(R.string.plan_action_snooze_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.plan_snooze_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(top = 24.dp),
            )
            Text(
                text = stringResource(R.string.plan_snooze_text, reminderName),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            DatePicker(
                state = pickerState,
                title = null,
                headline = null,
            )
        }
    }
}

private const val MILLIS_PER_DAY = 86_400_000L
