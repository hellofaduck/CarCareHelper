package com.carcarehelper.app.ui.settings

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.carcarehelper.app.data.importing.LegacyImportSummary
import com.carcarehelper.app.data.importing.LegacyParseError
import com.carcarehelper.app.data.importing.MyCarImportSummary
import com.carcarehelper.app.data.importing.MyCarParseError
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * Previews of the Data import card (kept in a sibling file so the card file
 * stays lean, same pattern as SettingsScreenPreviews): ready/empty garage,
 * running, RU, and both result dialogs (CSV errors + MyCar JSON with the
 * reroute note) in dark mode, plus 1.3x font scale.
 */
private val PREVIEW_CSV_SUMMARY =
    LegacyImportSummary(
        operations = 11,
        parts = 4,
        tireSets = 2,
        errors =
            listOf(
                LegacyParseError(rowLineNumber = 12, section = "Сервис", reason = "Unknown service type 'НЛО'"),
                LegacyParseError(rowLineNumber = 30, section = "Детали", reason = "Unknown part status 'НЛО'"),
            ),
    )

private val PREVIEW_MYCAR_SUMMARY =
    MyCarImportSummary(
        vehicles = 1,
        operations = 12,
        operationItems = 7,
        odometerEntries = 30,
        parts = 5,
        tireSets = 2,
        insurances = 1,
        plannedItems = 3,
        skippedFuel = 140,
        skippedOther = 2,
        errors = listOf(MyCarParseError(path = "CarsData[0].events[4]", reason = "Unknown event type 'wash'")),
    )

@Preview(showBackground = true)
@Composable
private fun ImportSectionReadyPreview() {
    CarCareHelperTheme {
        ImportSection(
            state = ImportUiState(),
            onImportCsv = {},
            onImportJson = {},
            onDismissResult = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ImportSectionNoVehiclePreview() {
    CarCareHelperTheme {
        ImportSection(
            state = ImportUiState(),
            onImportCsv = {},
            onImportJson = {},
            onDismissResult = {},
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun ImportSectionRuPreview() {
    CarCareHelperTheme {
        ImportSection(
            state = ImportUiState(running = true),
            onImportCsv = {},
            onImportJson = {},
            onDismissResult = {},
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ImportSectionCsvResultPreview() {
    CarCareHelperTheme {
        ImportSection(
            state = ImportUiState(result = ImportResult.Csv(PREVIEW_CSV_SUMMARY)),
            onImportCsv = {},
            onImportJson = {},
            onDismissResult = {},
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ImportSectionMyCarResultPreview() {
    CarCareHelperTheme {
        ImportSection(
            state = ImportUiState(result = ImportResult.MyCarJson(PREVIEW_MYCAR_SUMMARY, rerouted = true)),
            onImportCsv = {},
            onImportJson = {},
            onDismissResult = {},
        )
    }
}

@Preview(showBackground = true, fontScale = 1.3f)
@Composable
private fun ImportSectionLargeFontPreview() {
    CarCareHelperTheme {
        ImportSection(
            state = ImportUiState(),
            onImportCsv = {},
            onImportJson = {},
            onDismissResult = {},
        )
    }
}
