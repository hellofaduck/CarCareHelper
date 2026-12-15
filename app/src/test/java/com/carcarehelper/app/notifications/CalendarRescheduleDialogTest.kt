package com.carcarehelper.app.notifications

import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The «Перенести на…» picker an overdue reminder's «в календарь» tap opens
 * (issue #29): it starts on today, confirm hands exactly the chosen epoch day
 * over, and cancel/dismiss hands nothing — the caller decides what each
 * callback does (the activity inserts on confirm, finishes on cancel).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CalendarRescheduleDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var confirmedDay: Long? = null
    private var dismissed = false

    @Test
    fun dialog_prefilledWithToday_confirmHandsOverTodaysEpochDay() {
        setDialog()

        waitUntilShown()
        composeRule.onNodeWithText("Add").performClick()

        composeRule.runOnIdle {
            // Untouched picker = the prefill: today, converted back to epoch day.
            assertEquals(LocalDate.now().toEpochDay(), confirmedDay)
            assertFalse(dismissed)
        }
    }

    @Test
    fun dialog_cancelForwardsDismissOnly() {
        setDialog()

        waitUntilShown()
        composeRule.onNodeWithText("Cancel").performClick()

        composeRule.runOnIdle {
            assertTrue(dismissed)
            assertEquals(null, confirmedDay)
        }
    }

    private fun setDialog() {
        composeRule.setContent {
            CarCareHelperTheme {
                CalendarRescheduleDialog(
                    onDismiss = { dismissed = true },
                    onConfirm = { day -> confirmedDay = day },
                )
            }
        }
    }

    private fun waitUntilShown() {
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Reschedule to…").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 30_000L
    }
}
