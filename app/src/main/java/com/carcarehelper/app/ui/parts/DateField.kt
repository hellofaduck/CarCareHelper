package com.carcarehelper.app.ui.parts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.ui.timeline.formatEpochDay
import java.time.LocalDate

/**
 * Read-only localized date field that opens a Material 3 date picker on tap.
 * The picker works in UTC epoch days, matching [LocalDate.toEpochDay].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateField(
    value: LocalDate,
    onValueChange: (LocalDate) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    var showPicker by remember { mutableStateOf(false) }
    val a11yDescription =
        stringResource(
            R.string.date_field_value_fmt,
            label,
            formatEpochDay(value.toEpochDay()),
        )

    Box(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = formatEpochDay(value.toEpochDay()),
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { Icon(imageVector = Icons.Filled.DateRange, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        // Read-only text fields swallow taps, so overlay a clickable area covering
        // the whole field (trailing icon included). The overlay carries the
        // button semantics itself — otherwise it would be invisible to TalkBack
        // and UI automation (an unlabeled transparent box over the field).
        Box(
            modifier =
                Modifier
                    .matchParentSize()
                    .clip(MaterialTheme.shapes.extraSmall)
                    .clickable { showPicker = true }
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = a11yDescription
                    },
        )
    }

    if (showPicker) {
        val pickerState =
            rememberDatePickerState(initialSelectedDateMillis = value.toEpochDay() * MILLIS_PER_DAY)
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val millis = pickerState.selectedDateMillis
                        if (millis != null) {
                            onValueChange(LocalDate.ofEpochDay(millis / MILLIS_PER_DAY))
                        }
                        showPicker = false
                    },
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

/**
 * An OPTIONAL date, the Android mirror of the iOS toggle-armed DatePicker:
 * a checkbox row carrying the field's label plus the [DateField] while it is
 * armed. Unchecking clears the value (the caller stores the armed flag, so
 * the date only persists while the box is ticked).
 */
@Composable
internal fun OptionalDateField(
    armed: Boolean,
    onArmedChange: (Boolean) -> Unit,
    value: LocalDate,
    onValueChange: (LocalDate) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = armed,
                        onValueChange = onArmedChange,
                        role = Role.Checkbox,
                    ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = armed, onCheckedChange = null)
            Text(label)
        }
        if (armed) {
            DateField(
                value = value,
                onValueChange = onValueChange,
                label = label,
            )
        }
    }
}

private const val MILLIS_PER_DAY = 86_400_000L

@Preview(showBackground = true)
@Composable
private fun DateFieldPreview() {
    CarCareHelperTheme {
        DateField(
            value = LocalDate.of(2026, 11, 20),
            onValueChange = {},
            label = stringResource(R.string.field_install_date),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun OptionalDateFieldPreview() {
    CarCareHelperTheme {
        OptionalDateField(
            armed = true,
            onArmedChange = {},
            value = LocalDate.of(2026, 11, 20),
            onValueChange = {},
            label = stringResource(R.string.field_install_date),
        )
    }
}
