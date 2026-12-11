package com.carcarehelper.app.ui.parts

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Compose UI tests for [DateField] a11y: the tap overlay over the read-only
 * field must expose button semantics (role + "label: date" description) so
 * TalkBack and UI automation can find and activate it; activating opens the
 * picker exactly like a tap on the field.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DateFieldTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun overlay_isFindByContentDescription_containingLabel() {
        composeRule.setContent {
            CarCareHelperTheme {
                DateField(
                    value = LocalDate.of(2026, 11, 20),
                    onValueChange = {},
                    label = "Install date",
                )
            }
        }

        composeRule.onNodeWithContentDescription("Install date", substring = true).assertIsDisplayed()
    }

    @Test
    fun overlay_click_opensDatePicker() {
        composeRule.setContent {
            CarCareHelperTheme {
                DateField(
                    value = LocalDate.of(2026, 11, 20),
                    onValueChange = {},
                    label = "Install date",
                )
            }
        }

        composeRule.onNodeWithContentDescription("Install date", substring = true).performClick()

        // The picker dialog opened: its confirm/cancel actions are reachable.
        composeRule.onNodeWithText("Cancel").assertIsDisplayed()
        composeRule.onNodeWithText("Save").assertIsDisplayed()
    }

    @Test
    fun picker_save_reportsSelectedDate() {
        var picked: LocalDate? = null
        composeRule.setContent {
            CarCareHelperTheme {
                DateField(
                    value = LocalDate.of(2026, 11, 20),
                    onValueChange = { picked = it },
                    label = "Install date",
                )
            }
        }

        composeRule.onNodeWithContentDescription("Install date", substring = true).performClick()
        // The initial selection is the field's date, so Save re-reports it.
        composeRule.onNodeWithText("Save").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) { picked != null }
        assertEquals(LocalDate.of(2026, 11, 20), picked)
    }

    private companion object {
        const val TIMEOUT_MILLIS = 5_000L
    }
}
