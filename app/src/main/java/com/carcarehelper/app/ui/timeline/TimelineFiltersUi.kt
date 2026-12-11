package com.carcarehelper.app.ui.timeline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * The optional filter bar under the Mileage hero: year and work-type dropdowns
 * side by side, each defaulting to «все». Dumb composable — the selection and
 * the option lists come from [TimelineUiState], changes go back to
 * [TimelineViewModel.setFilter] through the screen.
 */
@Composable
internal fun TimelineFilterBar(
    selection: TimelineFilterSelection,
    years: List<Int>,
    kinds: List<TimelineRowKind>,
    onSelectionChange: (TimelineFilterSelection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val allLabel = stringResource(R.string.timeline_filter_all)
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterDropdown(
            label = stringResource(R.string.timeline_filter_year),
            allLabel = allLabel,
            optionLabels = years.map { year -> year.toString() },
            selectedIndex = selection.year?.let { year -> years.indexOf(year) }?.takeIf { index -> index >= 0 },
            onIndexSelect = { index -> onSelectionChange(selection.copy(year = index?.let { years[it] })) },
            modifier = Modifier.weight(1f),
        )
        FilterDropdown(
            label = stringResource(R.string.timeline_filter_work_type),
            allLabel = allLabel,
            optionLabels = kinds.map { kind -> timelineRowKindLabel(kind) },
            selectedIndex = selection.kind?.let { kind -> kinds.indexOf(kind) }?.takeIf { index -> index >= 0 },
            onIndexSelect = { index -> onSelectionChange(selection.copy(kind = index?.let { kinds[it] })) },
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * One «все»-led dropdown: [optionLabels] are the offered values (always
 * preceded by the «все» item), [selectedIndex] mirrors the chosen value and is
 * null when it shows «все». Selecting the «все» item reports null; the caller
 * maps indices back to typed values, so no string round-trip is involved.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterDropdown(
    label: String,
    allLabel: String,
    optionLabels: List<String>,
    selectedIndex: Int?,
    onIndexSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = selectedIndex?.let { optionLabels[it] } ?: allLabel,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(allLabel) },
                onClick = {
                    onIndexSelect(null)
                    expanded = false
                },
            )
            optionLabels.forEachIndexed { index, optionLabel ->
                DropdownMenuItem(
                    text = { Text(optionLabel) },
                    onClick = {
                        onIndexSelect(index)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun timelineRowKindLabel(kind: TimelineRowKind): String =
    when (kind) {
        TimelineRowKind.OPERATION -> stringResource(R.string.timeline_filter_kind_operation)
        TimelineRowKind.ODOMETER_CHANGE -> stringResource(R.string.timeline_filter_kind_odometer)
        TimelineRowKind.OIL_CHECK -> stringResource(R.string.timeline_filter_kind_oil_check)
    }

@Preview(showBackground = true)
@Composable
private fun TimelineFilterBarPreview() {
    CarCareHelperTheme {
        TimelineFilterBar(
            selection = TimelineFilterSelection(year = 2024, kind = TimelineRowKind.OPERATION),
            years = listOf(2025, 2024),
            kinds = listOf(TimelineRowKind.OPERATION, TimelineRowKind.ODOMETER_CHANGE),
            onSelectionChange = {},
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun TimelineFilterBarRuPreview() {
    CarCareHelperTheme {
        TimelineFilterBar(
            selection = TimelineFilterSelection.ALL,
            years = listOf(2025, 2024),
            kinds = listOf(TimelineRowKind.OIL_CHECK),
            onSelectionChange = {},
        )
    }
}
