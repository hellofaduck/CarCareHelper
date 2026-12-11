package com.carcarehelper.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R

/**
 * "Data" card on the Settings tab (next to Backup). One "Import data" action
 * opens a chooser between the two import sources, MyCar JSON and the legacy
 * CSV export. Both always work: when the garage is empty, a CSV import
 * creates the car it lands in. Dumb composable — state and callbacks come
 * from [SettingsViewModel]; the result dialog appears while
 * [ImportUiState.result] is non-null.
 */
@Composable
internal fun ImportSection(
    state: ImportUiState,
    onImportCsv: () -> Unit,
    onImportJson: () -> Unit,
    onDismissResult: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var chooserOpen by rememberSaveable { mutableStateOf(false) }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.import_section_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(R.string.import_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(
                onClick = { chooserOpen = true },
                enabled = !state.running,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text =
                        stringResource(
                            if (state.running) R.string.import_running else R.string.import_action,
                        ),
                )
            }
        }
    }

    if (chooserOpen) {
        ImportFormatChooserDialog(
            onChooseJson = {
                chooserOpen = false
                onImportJson()
            },
            onChooseCsv = {
                chooserOpen = false
                onImportCsv()
            },
            onDismiss = { chooserOpen = false },
        )
    }

    state.result?.let { result ->
        ImportResultDialog(
            result = result,
            onDismiss = onDismissResult,
        )
    }
}

/**
 * The two import sources as named choices — no format auto-detection up
 * front. Both rows are always tappable.
 */
@Composable
private fun ImportFormatChooserDialog(
    onChooseJson: () -> Unit,
    onChooseCsv: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_choose_title)) },
        text = {
            Column {
                ChooserOption(
                    label = stringResource(R.string.import_choose_mycar),
                    onClick = onChooseJson,
                )
                ChooserOption(
                    label = stringResource(R.string.import_choose_csv),
                    onClick = onChooseCsv,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/** One full-width tappable option row. */
@Composable
private fun ChooserOption(
    label: String,
    onClick: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 12.dp),
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Import outcome: the summary line, an optional reroute note and the first errors. */
@Composable
private fun ImportResultDialog(
    result: ImportResult,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_result_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = summaryLine(result),
                    style = MaterialTheme.typography.bodyMedium,
                )
                rerouteNote(result)?.let { note ->
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                errorLines(result).takeIf { it.isNotEmpty() }?.let { lines ->
                    ErrorList(lines = lines)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.import_result_ok))
            }
        },
    )
}

/** The one-line import summary of whichever pipeline ran. */
@Composable
private fun summaryLine(result: ImportResult): String =
    when (result) {
        is ImportResult.Csv ->
            stringResource(
                R.string.import_result_summary,
                result.summary.operations,
                result.summary.parts,
                result.summary.tireSets,
                result.summary.errors.size,
            )
        is ImportResult.MyCarJson ->
            stringResource(
                R.string.import_mycar_result_summary,
                result.summary.vehicles,
                result.summary.operations,
                result.summary.operationItems,
                result.summary.odometerEntries,
                result.summary.parts,
                result.summary.tireSets,
                result.summary.insurances,
                result.summary.plannedItems,
                result.summary.skippedFuel,
                result.summary.skippedOther,
                result.summary.errors.size,
            )
    }

/**
 * The safety-net note shown when the sniffed format differed from what the
 * user chose (the file was still imported — with the other pipeline).
 */
@Composable
private fun rerouteNote(result: ImportResult): String? =
    when {
        result is ImportResult.MyCarJson && result.rerouted -> stringResource(R.string.import_rerouted_to_json)
        result is ImportResult.Csv && result.rerouted -> stringResource(R.string.import_rerouted_to_csv)
        else -> null
    }

@Composable
private fun errorLines(result: ImportResult): List<String> =
    when (result) {
        is ImportResult.Csv ->
            result.summary.errors.map { error ->
                stringResource(R.string.import_error_line, error.rowLineNumber, error.section, error.reason)
            }
        is ImportResult.MyCarJson ->
            result.summary.errors.map { error ->
                stringResource(R.string.import_mycar_error_line, error.path, error.reason)
            }
    }

/** Collapsed by default; expands to the first [MAX_ERROR_LINES] skipped rows. */
@Composable
private fun ErrorList(
    lines: List<String>,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TextButton(onClick = { expanded = !expanded }) {
            Text(
                text =
                    if (expanded) {
                        stringResource(R.string.import_errors_hide)
                    } else {
                        stringResource(R.string.import_errors_show, lines.size)
                    },
            )
        }
        if (expanded) {
            lines.take(MAX_ERROR_LINES).forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (lines.size > MAX_ERROR_LINES) {
                Text(
                    text = stringResource(R.string.import_errors_more, lines.size - MAX_ERROR_LINES),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** How many error lines the dialog lists before the "+N more" cutoff. */
private const val MAX_ERROR_LINES = 5
