package com.carcarehelper.app.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.carcarehelper.app.backup.RestorePlan
import com.carcarehelper.app.backup.StagedRestore
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Compose tests of the restore confirmation dialog: it shows the backup date,
 * the replace-all warning and the vehicle count, and only the explicit
 * error-colored "Replace" tap triggers the destructive callback. Also covers
 * the [SettingsContent] wiring (dialog rendered while a restore is pending).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RestoreConfirmDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun dialog_showsDateWarningAndVehicles_replacesOnlyOnExplicitTap() {
        var replaced = false
        var cancelled = false

        composeRule.setContent {
            CarCareHelperTheme {
                RestoreConfirmDialog(
                    plan = PLAN,
                    onReplace = { replaced = true },
                    onCancel = { cancelled = true },
                )
            }
        }

        val date = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()).format(Date(CREATED_AT))
        composeRule.onNodeWithText("Restore backup").assertIsDisplayed()
        composeRule.onNodeWithText("Backup from $date").assertIsDisplayed()
        composeRule.onNodeWithText("Restoring replaces ALL current data.").assertIsDisplayed()
        composeRule.onNodeWithText("Vehicles in the backup: 2").assertIsDisplayed()

        composeRule.onNodeWithText("Cancel").performClick()
        assertTrue(cancelled)
        assertFalse(replaced)

        composeRule.onNodeWithText("Replace").performClick()
        assertTrue(replaced)
    }

    @Test
    fun settingsContent_pendingRestore_rendersDialog_fromRestoreState() {
        var confirmed = false
        val actions =
            SettingsActions(
                onConfirmRestore = { confirmed = true },
            )

        composeRule.setContent {
            CarCareHelperTheme {
                SettingsContent(
                    state =
                        SettingsCardsState(
                            backup = BackupUiState(restore = RestoreUiState(pending = stagedRestore())),
                        ),
                    actions = actions,
                )
            }
        }

        composeRule.onNodeWithText("Restore from backup").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Replace").performClick()

        assertTrue(confirmed)
    }

    private fun stagedRestore() =
        StagedRestore(
            root = temp.newFolder(),
            database = File(temp.root, "carcare.db"),
            attachments = null,
            plan = PLAN,
        )

    private companion object {
        const val CREATED_AT = 1_763_000_000_000L
        val PLAN =
            RestorePlan(
                createdAtEpochMillis = CREATED_AT,
                csvRowCounts = mapOf("vehicles.csv" to 2, "operations.csv" to 11),
                attachmentCount = 3,
            )
    }
}
