package com.carcarehelper.app.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.carcarehelper.app.data.importing.LegacyImportSummary
import com.carcarehelper.app.data.importing.LegacyParseError
import com.carcarehelper.app.data.importing.MyCarImportSummary
import com.carcarehelper.app.data.importing.MyCarParseError
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Compose UI tests for the Data import card: the "Import data" button opens a
 * chooser between the MyCar JSON and legacy CSV sources, both options stay
 * tappable (the CSV row carries the needs-a-car hint when the garage is
 * empty), and the result dialogs (CSV + MyCar JSON, including the reroute
 * note) are driven by injected summaries — same slot-injection pattern as
 * BackupSectionTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ImportSectionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tappingImport_opensChooser_withBothSources() {
        composeRule.setContent {
            CarCareHelperTheme {
                ImportSection(
                    state = ImportUiState(),
                    onImportCsv = {},
                    onImportJson = {},
                    onDismissResult = {},
                )
            }
        }

        composeRule.onNodeWithText("Data").assertIsDisplayed()
        composeRule.onNodeWithText("Import data").assertIsEnabled()

        composeRule.onNodeWithText("Import data").performClick()
        composeRule.onNodeWithText("Choose import source").assertIsDisplayed()
        composeRule.onNodeWithText("Import from MyCar JSON").assertIsDisplayed()
        composeRule.onNodeWithText("Import from CSV (legacy export)").assertIsDisplayed()
        // The needs-a-car hint only belongs on the CSV option row.
        composeRule.onNodeWithText("Add a car first").assertDoesNotExist()
    }

    @Test
    fun chooser_jsonOption_launchesJsonPicker() {
        var jsonRequested = false
        var csvRequested = false
        composeRule.setContent {
            CarCareHelperTheme {
                ImportSection(
                    state = ImportUiState(),
                    onImportCsv = { csvRequested = true },
                    onImportJson = { jsonRequested = true },
                    onDismissResult = {},
                )
            }
        }

        composeRule.onNodeWithText("Import data").performClick()
        composeRule.onNodeWithText("Import from MyCar JSON").performClick()

        // JSON import brings its own vehicles — it stays available with an
        // empty garage, and choosing it closes the chooser.
        assertTrue(jsonRequested)
        assertFalse(csvRequested)
        composeRule.onNodeWithText("Choose import source").assertDoesNotExist()
    }

    @Test
    fun chooser_csvOption_tappableWithoutVehicle_andCarriesNoWarning() {
        var csvRequested = false
        composeRule.setContent {
            CarCareHelperTheme {
                ImportSection(
                    state = ImportUiState(),
                    onImportCsv = { csvRequested = true },
                    onImportJson = {},
                    onDismissResult = {},
                )
            }
        }

        composeRule.onNodeWithText("Import data").performClick()
        // An empty garage is fine — a CSV import creates its car — so the
        // chooser must not tell the user to add one first.
        composeRule.onNodeWithText("Add a car first").assertDoesNotExist()
        composeRule.onNodeWithText("Import from CSV (legacy export)").performClick()

        assertTrue(csvRequested)
    }

    @Test
    fun chooser_cancel_closesDialog_withoutRequestingAnything() {
        var requested = false
        composeRule.setContent {
            CarCareHelperTheme {
                ImportSection(
                    state = ImportUiState(),
                    onImportCsv = { requested = true },
                    onImportJson = { requested = true },
                    onDismissResult = {},
                )
            }
        }

        composeRule.onNodeWithText("Import data").performClick()
        composeRule.onNodeWithText("Cancel").performClick()

        composeRule.onNodeWithText("Choose import source").assertDoesNotExist()
        assertFalse(requested)
    }

    @Test
    fun resultDialog_csv_showsSummary_andExpandsErrors() {
        val summary =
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
        composeRule.setContent {
            CarCareHelperTheme {
                ImportSection(
                    state = ImportUiState(result = ImportResult.Csv(summary)),
                    onImportCsv = {},
                    onImportJson = {},
                    onDismissResult = {},
                )
            }
        }

        composeRule.onNodeWithText(SUMMARY_WITH_ERRORS).assertIsDisplayed()

        // Errors are collapsed until asked for.
        composeRule.onNodeWithText(ERROR_LINE_1).assertDoesNotExist()
        composeRule.onNodeWithText("Show errors (2)").performClick()
        composeRule.onNodeWithText(ERROR_LINE_1).assertIsDisplayed()
        composeRule.onNodeWithText(ERROR_LINE_2).assertIsDisplayed()
        // The MyCar reroute note never appears on a plain CSV result.
        composeRule.onNodeWithText(REROUTED_TO_JSON_NOTE).assertDoesNotExist()
    }

    @Test
    fun resultDialog_mycar_showsRichSummary_rerouteNote_andErrors() {
        val summary =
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
        composeRule.setContent {
            CarCareHelperTheme {
                ImportSection(
                    state = ImportUiState(result = ImportResult.MyCarJson(summary, rerouted = true)),
                    onImportCsv = {},
                    onImportJson = {},
                    onDismissResult = {},
                )
            }
        }

        composeRule.onNodeWithText(MYCAR_SUMMARY).assertIsDisplayed()
        composeRule.onNodeWithText(REROUTED_TO_JSON_NOTE).assertIsDisplayed()

        composeRule.onNodeWithText("Show errors (1)").performClick()
        composeRule.onNodeWithText(MYCAR_ERROR_LINE).assertIsDisplayed()
    }

    @Test
    fun resultDialog_withoutErrors_hasNoErrorToggle() {
        composeRule.setContent {
            CarCareHelperTheme {
                ImportSection(
                    state =
                        ImportUiState(
                            result =
                                ImportResult.Csv(
                                    LegacyImportSummary(operations = 11, parts = 4, tireSets = 2, errors = emptyList()),
                                ),
                        ),
                    onImportCsv = {},
                    onImportJson = {},
                    onDismissResult = {},
                )
            }
        }

        composeRule.onNodeWithText(SUMMARY_WITHOUT_ERRORS).assertIsDisplayed()
        composeRule.onNodeWithText("Show errors (0)").assertDoesNotExist()
    }

    @Test
    fun resultDialog_ok_dismisses() {
        var dismissed = false
        val summary = LegacyImportSummary(operations = 1, parts = 0, tireSets = 0, errors = emptyList())
        composeRule.setContent {
            CarCareHelperTheme {
                ImportSection(
                    state = ImportUiState(result = ImportResult.Csv(summary)),
                    onImportCsv = {},
                    onImportJson = {},
                    onDismissResult = { dismissed = true },
                )
            }
        }

        composeRule.onNodeWithText("OK").performClick()
        assertTrue(dismissed)
    }

    private companion object {
        const val SUMMARY_WITH_ERRORS = "Imported: operations 11 · parts 4 · tire sets 2 · errors 2"

        const val SUMMARY_WITHOUT_ERRORS = "Imported: operations 11 · parts 4 · tire sets 2 · errors 0"

        const val ERROR_LINE_1 = "Line 12 (Сервис): Unknown service type 'НЛО'"

        const val ERROR_LINE_2 = "Line 30 (Детали): Unknown part status 'НЛО'"

        const val MYCAR_SUMMARY =
            "Imported: cars 1 · operations 12 (item rows 7) · odometer entries 30 · parts 5 · " +
                "tire sets 2 · insurances 1 · planned items 3 · skipped: fuel 140, other 2 · errors 1"

        const val REROUTED_TO_JSON_NOTE =
            "The picked file looked like a MyCar JSON backup — imported as JSON."

        const val MYCAR_ERROR_LINE = "CarsData[0].events[4]: Unknown event type 'wash'"
    }
}
