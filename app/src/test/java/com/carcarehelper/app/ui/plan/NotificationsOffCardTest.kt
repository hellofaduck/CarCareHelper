package com.carcarehelper.app.ui.plan

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The "reminders are off" card and the rationale dialog: what they show, and
 * that their buttons reach the screen's actions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NotificationsOffCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var enableClicks = 0
    private var settingsClicks = 0

    private val recordingActions =
        object : PlanActions {
            override fun onAddPlan() = Unit

            override fun onAddTodo() = Unit

            override fun onMarkPlanDone(ignored: Long) = Unit

            override fun onCancelPlan(ignored: Long) = Unit

            override fun onDeletePlan(ignored: Long) = Unit

            override fun onAddInsurance() = Unit

            override fun onEditInsurance(ignored: Long) = Unit

            override fun onToCalendar(ignored: PlannedMaintenanceEntity) = Unit

            override fun onEnableNotifications() {
                enableClicks++
            }

            override fun onOpenAppSettings() {
                settingsClicks++
            }
        }

    private val vehicle =
        VehicleEntity(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000L)

    @Test
    fun card_offersToTurnRemindersOn() {
        setCard(showSettingsLink = false)

        composeRule.onNodeWithText("Reminders are off").assertIsDisplayed()
        composeRule.onNodeWithText("Turn on").performClick()

        composeRule.runOnIdle {
            assertEquals(1, enableClicks)
            assertEquals(0, settingsClicks)
        }
    }

    @Test
    fun card_hidesTheSettingsLinkUntilARequestWasDeclined() {
        setCard(showSettingsLink = false)

        composeRule.onNodeWithText("Open app settings").assertDoesNotExist()
    }

    @Test
    fun card_afterADeclinedRequest_offersBothRoutes() {
        setCard(showSettingsLink = true)

        composeRule.onNodeWithText("Open app settings").performClick()

        composeRule.runOnIdle { assertEquals(1, settingsClicks) }
    }

    @Test
    fun planContent_leadsWithTheCardWhileNotificationsAreOff() {
        setPlanContent(notificationsOff = NotificationsOffState(showSettingsLink = false))

        composeRule.onNodeWithText("Reminders are off").assertIsDisplayed()

        composeRule.onNodeWithText("Turn on").performClick()

        composeRule.runOnIdle { assertEquals(1, enableClicks) }
    }

    @Test
    fun planContent_showsNoCardOnceNotificationsAreAllowed() {
        setPlanContent(notificationsOff = null)

        composeRule.onNodeWithText("Reminders are off").assertDoesNotExist()
        composeRule.onNodeWithText("Reminders").assertIsDisplayed()
    }

    private fun setCard(showSettingsLink: Boolean) {
        composeRule.setContent {
            CarCareHelperTheme {
                NotificationsOffCard(
                    showSettingsLink = showSettingsLink,
                    onEnable = recordingActions::onEnableNotifications,
                    onOpenSettings = recordingActions::onOpenAppSettings,
                )
            }
        }
    }

    private fun setPlanContent(notificationsOff: NotificationsOffState?) {
        composeRule.setContent {
            CarCareHelperTheme {
                PlanContent(
                    state = PlanUiState(initialLoading = false, vehicle = vehicle),
                    actions = recordingActions,
                    notificationsOff = notificationsOff,
                )
            }
        }
    }
}
