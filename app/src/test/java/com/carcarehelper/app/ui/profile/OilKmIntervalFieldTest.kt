package com.carcarehelper.app.ui.profile

import android.os.Looper
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The oil section's mileage-interval field under Robolectric: it appears only
 * while the days reminder is on, persists every valid value (empty = not
 * tracked), shows its current value, flags input that is not a whole number
 * greater than 0 without persisting it, and keeps the "optional · saved
 * automatically" hint below the field whenever no error replaces it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OilKmIntervalFieldTest {
    @get:Rule
    val composeRule = createComposeRule()

    /** Every value the section tried to persist, in order. */
    private val persisted = mutableListOf<Int?>()

    private fun setContent(
        intervalDays: Int?,
        intervalKm: Int?,
    ) {
        composeRule.setContent {
            CarCareHelperTheme {
                OilCheckSection(
                    intervalDays = intervalDays,
                    intervalKm = intervalKm,
                    checks = emptyList(),
                    actions =
                        OilCheckActions(
                            onIntervalChange = {},
                            onIntervalKmChange = { km -> persisted += km },
                        ),
                )
            }
        }
    }

    /** Waits until the km field is on screen, then returns its interaction. */
    private fun ComposeContentTestRule.kmField(): SemanticsNodeInteraction {
        waitUntil(30_000) {
            shadowOf(Looper.getMainLooper()).idle()
            onAllNodesWithText(KM_FIELD_LABEL).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithText(KM_FIELD_LABEL)
    }

    @Test
    fun reminderOff_kmFieldIsHidden() {
        setContent(intervalDays = null, intervalKm = null)
        composeRule.runOnIdle { }
        composeRule.onNodeWithText(KM_FIELD_LABEL).assertDoesNotExist()
        composeRule.onNodeWithText(KM_FIELD_HINT).assertDoesNotExist()
    }

    @Test
    fun reminderOn_emptyConfig_fieldAppearsEmpty_typingPersistsTheValue() {
        setContent(intervalDays = 14, intervalKm = null)

        // The supporting hint explains both "optional" and auto-save.
        composeRule.waitUntil(30_000) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText(KM_FIELD_HINT).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(KM_FIELD_HINT).assertExists()

        composeRule.kmField().performTextInput("10000")

        composeRule.runOnIdle { }
        assertEquals(listOf(10_000), persisted)
    }

    @Test
    fun configuredKm_shownInTheField_clearingPersistsNull() {
        setContent(intervalDays = 14, intervalKm = 10_000)
        val field = composeRule.kmField()
        field.assertTextContains("10000")

        field.performTextClearance()
        composeRule.runOnIdle { }
        assertEquals(listOf<Int?>(null), persisted)
    }

    @Test
    fun invalidInput_flagsTheField_andPersistsNothing() {
        setContent(intervalDays = 14, intervalKm = null)
        composeRule.kmField().performTextInput("0")

        composeRule.waitUntil(30_000) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText(KM_FIELD_ERROR).fetchSemanticsNodes().isNotEmpty()
        }
        // The error takes the supporting slot; the hint must not linger under it.
        composeRule.onNodeWithText(KM_FIELD_HINT).assertDoesNotExist()
        composeRule.runOnIdle { }
        assertEquals("zero must not reach the persistence callback", emptyList<Int?>(), persisted)
    }

    private companion object {
        const val KM_FIELD_LABEL = "Interval, km"
        const val KM_FIELD_HINT = "Optional · saved automatically"
        const val KM_FIELD_ERROR = "Enter a whole number greater than 0"
    }
}
