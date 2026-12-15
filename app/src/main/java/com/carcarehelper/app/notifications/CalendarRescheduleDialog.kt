package com.carcarehelper.app.notifications

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import java.time.LocalDate

/**
 * «Перенести на…» — the date picker an OVERDUE reminder's «в календарь» tap
 * opens (see [CalendarInsertStep]). Prefilled with today (the usual answer:
 * put it on today's list); past days stay selectable, because logging the
 * event on the day the work was actually due is a legitimate choice. Confirm
 * hands the chosen epoch day to [onConfirm]; cancel hands nothing — the
 * notification stays retryable.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarRescheduleDialog(
    onDismiss: () -> Unit,
    onConfirm: (chosenEpochDay: Long) -> Unit,
) {
    // The picker works in UTC epoch millis; millis / MILLIS_PER_DAY is the
    // epoch day, same base [LocalDate.toEpochDay] uses.
    val todayStart = remember { LocalDate.now().toEpochDay() * MILLIS_PER_DAY }
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = todayStart)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    pickerState.selectedDateMillis?.let { millis -> onConfirm(millis / MILLIS_PER_DAY) }
                },
            ) {
                Text(stringResource(R.string.calendar_reschedule_confirm))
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
                text = stringResource(R.string.calendar_reschedule_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(top = 24.dp),
            )
            DatePicker(
                state = pickerState,
                title = null,
                headline = null,
                showModeToggle = false,
            )
        }
    }
}

private const val MILLIS_PER_DAY = 86_400_000L
