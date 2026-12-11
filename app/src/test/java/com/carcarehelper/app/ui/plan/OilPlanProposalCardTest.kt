package com.carcarehelper.app.ui.plan

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.carcarehelper.app.core.reminders.OilPlanProposal
import com.carcarehelper.app.core.wear.WearThreshold
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The «Пора менять масло» card: exactly two put-off actions («Скрыть» and
 * «Отложить до…») — the old «В план ТО» button and the whole add-to-plan path
 * are gone — plus where each action leads.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OilPlanProposalCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var hideClicks = 0
    private var snoozedUntil: Long? = null

    private val proposal =
        OilPlanProposal(
            vehicleId = 1L,
            dueEpochDay = LocalDate.of(2026, 12, 10).toEpochDay(),
            dueKm = 140_000,
            threshold = WearThreshold.OVERDUE,
            windowKey = "${LocalDate.of(2026, 12, 10).toEpochDay()}|140000",
        )

    @Test
    fun card_showsExactlyTheTwoPutOffActions_andNoAddToPlan() {
        setCard()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Hide").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Hide").assertIsDisplayed()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Postpone until…").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Postpone until…").assertIsDisplayed()
        // The old «В план ТО» path is gone for good.
        composeRule.onNodeWithText("Add to plan").assertDoesNotExist()
        // Exactly two actions: the card itself and its texts are not clickable.
        assertEquals(2, composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
    }

    @Test
    fun card_hide_forwardsToTheAction() {
        setCard()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Hide").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Hide").performClick()

        composeRule.runOnIdle {
            assertEquals(1, hideClicks)
            assertEquals(null, snoozedUntil)
        }
    }

    @Test
    fun card_snooze_opensTheCalendar_andConfirmsWithTheChosenDay() {
        setCard()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Postpone until…").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Postpone until…").performClick()
        // The calendar dialog opens with the snooze explanation.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Postpone the oil change").fetchSemanticsNodes().isNotEmpty()
        }

        // The picker starts on today (already selectable) — confirming snoozes
        // the card through today, so it returns tomorrow.
        composeRule.onNodeWithText("Snooze").performClick()
        composeRule.runOnIdle {
            assertEquals(0, hideClicks)
            assertEquals(LocalDate.now().toEpochDay(), snoozedUntil)
        }
    }

    private fun setCard() {
        composeRule.setContent {
            CarCareHelperTheme {
                OilPlanProposalCard(
                    state = OilPlanProposalCardState(vehicleId = 1L, proposal = proposal),
                    onHide = { hideClicks++ },
                    onSnooze = { day -> snoozedUntil = day },
                )
            }
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 30_000L
    }
}
