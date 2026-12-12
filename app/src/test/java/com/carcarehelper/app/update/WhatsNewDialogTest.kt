package com.carcarehelper.app.update

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.carcarehelper.app.ui.settings.WhatsNewDialog
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Compose tests of the «What's new» dialog (state is passed in, same pattern
 * as [UpdateSectionTest]): the title, the version line and the sanitized
 * notes render, and Close fires the dismiss callback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WhatsNewDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val dismissals = mutableListOf<String>()

    private fun setContent(notes: String) {
        dismissals.clear()
        composeRule.setContent {
            CarCareHelperTheme {
                WhatsNewDialog(
                    versionName = "0.2.0",
                    notes = notes,
                    onDismiss = { dismissals += "dismiss" },
                )
            }
        }
    }

    @Test
    fun dialog_showsTitleVersionAndNotes() {
        setContent(notes = "Tire set history\nFaster import")

        composeRule.onNodeWithText("What's new").assertIsDisplayed()
        composeRule.onNodeWithText("Version 0.2.0").assertIsDisplayed()
        composeRule.onNodeWithText("Tire set history\nFaster import").assertIsDisplayed()
    }

    @Test
    fun dialog_closeButton_firesTheDismissCallback() {
        setContent(notes = "Tire set history")

        composeRule.onNodeWithText("Close").performClick()

        assertEquals(listOf("dismiss"), dismissals)
    }
}
