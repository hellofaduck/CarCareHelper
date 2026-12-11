package com.carcarehelper.app.ui.profile

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.carcarehelper.app.data.db.entity.OilCheckEntity
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The profile's «Проверка уровня масла» section carries measurement
 * notifications ONLY: the interval selector and the check history. The
 * «Пора менять масло» proposal card has moved to the Plan tab and must never
 * appear here — even when an oil change is overdue by every measure.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OilCheckSectionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun oilCheckSection_showsMeasurementNotifications_andNoProposalCard() {
        // One check 20 days old against a 14-day interval — under the old
        // wiring this state produced the proposal banner right here.
        val checks =
            listOf(
                OilCheckEntity(
                    id = 1L,
                    vehicleId = 1L,
                    epochDay = LocalDate.of(2026, 5, 26).toEpochDay(),
                    odometerKm = 130_000,
                    levelPercent = 80,
                ),
            )
        composeRule.setContent {
            CarCareHelperTheme {
                OilCheckSection(
                    intervalDays = 14,
                    intervalKm = null,
                    checks = checks,
                    actions = OilCheckActions(),
                )
            }
        }

        // The measurement notifications are all in place.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Oil level checks").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Oil level checks").assertIsDisplayed()
        composeRule.onNodeWithText("Every 14 days").assertIsDisplayed()
        composeRule.onNodeWithText("Record a check").assertIsDisplayed()

        // The proposal card is not a part of this section anymore.
        composeRule.onNodeWithText("Time to change the oil").assertDoesNotExist()
        composeRule.onNodeWithText("Add to plan").assertDoesNotExist()
        composeRule.onNodeWithText("Hide").assertDoesNotExist()
        composeRule.onNodeWithText("Postpone until…").assertDoesNotExist()
    }

    private companion object {
        const val TIMEOUT_MILLIS = 30_000L
    }
}
