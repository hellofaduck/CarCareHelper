package com.carcarehelper.app.update

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.settings.UpdateCardState
import com.carcarehelper.app.ui.settings.UpdateSection
import com.carcarehelper.app.ui.settings.updateEventMessage
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Compose tests of the update card itself (the state is passed in): every
 * machine state renders its own body and fires its own callback, and the
 * always-visible automatic-updates switch reports flips to its callback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateSectionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val checks = mutableListOf<String>()
    private val toggles = mutableListOf<Boolean>()

    private fun setContent(card: UpdateCardState) {
        checks.clear()
        toggles.clear()
        composeRule.setContent {
            CarCareHelperTheme {
                UpdateSection(
                    card = card,
                    onCheck = { checks += "check" },
                    onToggleAutoUpdate = { toggles += it },
                    onDownload = { checks += "download" },
                    onInstall = { checks += "install" },
                )
            }
        }
    }

    private fun idleCard(autoUpdateEnabled: Boolean = false): UpdateCardState =
        UpdateCardState(
            state = UpdateState.Idle,
            autoUpdateEnabled = autoUpdateEnabled,
            currentVersion = "0.1.0",
        )

    @Test
    fun idle_showsVersion_toggleRowAndTheCheckButton() {
        setContent(idleCard())

        composeRule.onNodeWithText("Update").assertIsDisplayed()
        composeRule.onNodeWithText("Current version: 0.1.0").assertIsDisplayed()
        composeRule.onNodeWithText(AUTO_TITLE).assertIsDisplayed().assertIsOff()
        composeRule.onNodeWithText(AUTO_SUMMARY).assertIsDisplayed()
        composeRule.onNodeWithText("Check for updates").performClick()
        assertEquals(listOf("check"), checks)
    }

    @Test
    fun toggleRow_off_reportsTrue_andRendersOff() {
        setContent(idleCard(autoUpdateEnabled = false))

        composeRule.onNodeWithText(AUTO_TITLE).assertIsOff().performClick()

        assertEquals(listOf(true), toggles)
    }

    @Test
    fun toggleRow_on_reportsFalse_andRendersOn() {
        setContent(idleCard(autoUpdateEnabled = true))

        composeRule.onNodeWithText(AUTO_TITLE).assertIsOn().performClick()

        assertEquals(listOf(false), toggles)
    }

    @Test
    fun checking_showsTheCheckingLabel() {
        setContent(UpdateCardState(state = UpdateState.Checking, currentVersion = "0.1.0"))

        composeRule.onNodeWithText("Checking…").assertIsDisplayed()
    }

    @Test
    fun available_showsVersionNotes_andTheDownloadButton() {
        setContent(
            UpdateCardState(
                state = UpdateState.Available(release = release(notes = "Tire set history")),
                currentVersion = "0.1.0",
            ),
        )

        composeRule.onNodeWithText("Version 0.2.0 is available").assertIsDisplayed()
        composeRule.onNodeWithText("Tire set history").assertIsDisplayed()
        composeRule.onNodeWithText("Download").performClick()
        assertEquals(listOf("download"), checks)
    }

    @Test
    fun available_withoutNotes_showsNoNotesLine() {
        setContent(
            UpdateCardState(
                state = UpdateState.Available(release = release(notes = null)),
                currentVersion = "0.1.0",
            ),
        )

        composeRule.onNodeWithText("Version 0.2.0 is available").assertIsDisplayed()
        composeRule.onNodeWithText("Download").assertIsDisplayed()
    }

    @Test
    fun available_notesWithChecksumLine_showsTheHumanLines_only() {
        setContent(
            UpdateCardState(
                state =
                    UpdateState.Available(
                        release =
                            release(
                                notes = "Tire set history\n\nsha256: $TEST_SHA256\n\nFaster import.",
                            ),
                    ),
                currentVersion = "0.1.0",
            ),
        )

        composeRule.onNodeWithText("Tire set history\n\nFaster import.").assertIsDisplayed()
        composeRule.onNodeWithText(TEST_SHA256, substring = true).assertDoesNotExist()
    }

    @Test
    fun available_restoredPendingRelease_showsItsNotes() {
        // What survives process death: pending release restored from the store
        // (notes now ride along) and re-offered on the card.
        val restored =
            PendingRelease(
                tag = "v0.2.0",
                versionCode = 2,
                versionName = "0.2.0",
                apkAssetUrl = "https://example.com/CarCareHelper-0.2.0-2.apk",
                sha256 = null,
                notes = "Restored notes",
            )

        setContent(
            UpdateCardState(
                state = UpdateState.Available(release = restored.toReleaseInfo()),
                currentVersion = "0.1.0",
            ),
        )

        composeRule.onNodeWithText("Version 0.2.0 is available").assertIsDisplayed()
        composeRule.onNodeWithText("Restored notes").assertIsDisplayed()
    }

    @Test
    fun downloading_showsThePercentLabel() {
        setContent(
            UpdateCardState(
                state = UpdateState.Downloading(release = release(), percent = 40),
                currentVersion = "0.1.0",
            ),
        )

        composeRule.onNodeWithText("Downloading… 40%").assertIsDisplayed()
    }

    @Test
    fun ready_showsTheInstallButton() {
        setContent(
            UpdateCardState(
                state = UpdateState.Ready(release = release(), file = File("/cache/updates/x.apk")),
                currentVersion = "0.1.0",
            ),
        )

        composeRule.onNodeWithText("Install").performClick()
        assertEquals(listOf("install"), checks)
    }

    @Test
    fun eventMessage_mapsEveryOutcome() {
        val context: Context = RuntimeEnvironment.getApplication()

        assertEquals(
            context.getString(R.string.update_result_uptodate),
            updateEventMessage(context, UpdateUiEvent.UpToDate),
        )
        assertEquals(
            context.getString(R.string.update_error_not_found),
            updateEventMessage(context, UpdateUiEvent.NotFound),
        )
        assertEquals(
            context.getString(R.string.update_error_network),
            updateEventMessage(context, UpdateUiEvent.NetworkError),
        )
        assertEquals(
            context.getString(R.string.update_error_checksum),
            updateEventMessage(context, UpdateUiEvent.ChecksumError),
        )
        assertEquals(
            context.getString(R.string.update_error_generic),
            updateEventMessage(context, UpdateUiEvent.GenericError),
        )
        assertTrue(updateEventMessage(context, UpdateUiEvent.UpToDate).isNotEmpty())
    }

    private fun release(
        notes: String? = "Tire set history and faster import.",
        versionName: String = "0.2.0",
    ): ReleaseInfo =
        ReleaseInfo(
            tag = "v$versionName",
            versionCode = 2,
            versionName = versionName,
            apkAssetUrl = "https://example.com/CarCareHelper-$versionName-2.apk",
            apkAssetName = "CarCareHelper-$versionName-2.apk",
            sha256 = null,
            notes = notes,
        )

    private companion object {
        const val AUTO_TITLE = "Automatic updates from GitHub"
        const val AUTO_SUMMARY = "Check for updates once a day"
        const val TEST_SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}
