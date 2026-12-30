package com.carcarehelper.app.ui.plan

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.carcarehelper.app.core.reminders.PlanReminder
import com.carcarehelper.app.core.wear.WearThreshold
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The «Напоминания» block's plan cards: the state builder selects and sorts
 * them (overdue first), the rendered block shows every card with its status
 * chip and nothing else — no «всё под контролем» while plan cards are up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanReminderCardsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val today = LocalDate.now()

    @Test
    fun buildPlanUiState_selectsDuePlansOnly_overdueFirst() {
        val state =
            buildPlanUiState(
                snapshot =
                    PlanSnapshot(
                        vehicle = vehicle(),
                        parts = emptyList(),
                        insurances = emptyList(),
                        plannedItems =
                            listOf(
                                plannedItem(1, "Скорое ТО", dueEpochDay = today.plusDays(10).toEpochDay()),
                                plannedItem(2, "Просроченное ТО", dueEpochDay = today.minusDays(2).toEpochDay()),
                                plannedItem(3, "Далёкое ТО", dueEpochDay = today.plusDays(40).toEpochDay()),
                                plannedItem(4, "План без срока"),
                            ),
                        presets = emptyList(),
                        odometerEntries = emptyList(),
                    ),
                decisions = emptyMap(),
                today = today,
            )
        assertEquals(listOf("Просроченное ТО", "Скорое ТО"), state.planReminders.map { it.title })
    }

    @Test
    fun reminderBlock_showsEveryCardOverdueOnTop_withChips() {
        composeRule.setContent {
            CarCareHelperTheme {
                PlanContent(
                    state =
                        PlanUiState(
                            initialLoading = false,
                            vehicle = vehicle(),
                            reminders = emptyList(),
                            planReminders =
                                listOf(
                                    PlanReminder(
                                        planId = 1L,
                                        title = "Просроченное ТО",
                                        dueEpochDay = today.minusDays(2).toEpochDay(),
                                        dueKm = null,
                                        threshold = WearThreshold.OVERDUE,
                                    ),
                                    PlanReminder(
                                        planId = 2L,
                                        title = "Скорое ТО",
                                        dueEpochDay = today.plusDays(10).toEpochDay(),
                                        dueKm = 150_000,
                                        threshold = WearThreshold.APPROACHING,
                                    ),
                                ),
                        ),
                    actions = noOpActions(),
                )
            }
        }

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Просроченное ТО").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Просроченное ТО").assertIsDisplayed()
        composeRule.onNodeWithText("Скорое ТО").assertIsDisplayed()
        // The status chips come from the same WearThreshold buckets the engine
        // uses (Robolectric's default locale renders them in English).
        composeRule.onNodeWithText("Overdue").assertIsDisplayed()
        composeRule.onNodeWithText("Soon").assertIsDisplayed()
        // Plan cards are reminders — «всё под контролем» has no place next to them.
        composeRule.onNodeWithText("All under control").assertDoesNotExist()

        // The overdue card leads the block: its title sits above the soon one's.
        val overdueTop = cardTitleTopY("Просроченное ТО")
        val soonTop = cardTitleTopY("Скорое ТО")
        assertTrue("expected overdue card above the soon one", overdueTop < soonTop)
    }

    @Test
    fun planCard_clickOpensThePlanEditor() {
        val editedIds = mutableListOf<Long>()
        composeRule.setContent {
            CarCareHelperTheme {
                PlanContent(
                    state =
                        PlanUiState(
                            initialLoading = false,
                            vehicle = vehicle(),
                            planReminders =
                                listOf(
                                    PlanReminder(
                                        planId = 7L,
                                        title = "Замена тормозной жидкости",
                                        dueEpochDay = today.plusDays(4).toEpochDay(),
                                        dueKm = null,
                                        threshold = WearThreshold.APPROACHING,
                                    ),
                                ),
                        ),
                    actions =
                        object : PlanActions {
                            override fun onAddPlan() = Unit

                            override fun onAddTodo() = Unit

                            override fun onEditPlan(id: Long) {
                                editedIds += id
                            }

                            override fun onMarkPlanDone(id: Long) = Unit

                            override fun onCancelPlan(id: Long) = Unit

                            override fun onDeletePlan(id: Long) = Unit

                            override fun onAddInsurance() = Unit

                            override fun onEditInsurance(id: Long) = Unit

                            override fun onToCalendar(item: PlannedMaintenanceEntity) = Unit

                            override fun onEnableNotifications() = Unit

                            override fun onOpenAppSettings() = Unit
                        },
                )
            }
        }

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Замена тормозной жидкости").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Замена тормозной жидкости").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            editedIds.isNotEmpty()
        }
        assertEquals(listOf(7L), editedIds)
    }

    @Test
    fun allUnderControl_staysWhenNeitherRemindersNorPlanCardsExist() {
        composeRule.setContent {
            CarCareHelperTheme {
                PlanContent(
                    state = PlanUiState(initialLoading = false, vehicle = vehicle()),
                    actions = noOpActions(),
                )
            }
        }

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("All under control").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("All under control").assertIsDisplayed()
    }

    /** The root Y of a card title — the vertical order of cards in the block. */
    private fun cardTitleTopY(text: String): Float {
        val node = composeRule.onNodeWithText(text).fetchSemanticsNode()
        return node.positionInRoot.y
    }

    private fun noOpActions(): PlanActions =
        object : PlanActions {
            override fun onAddPlan() = Unit

            override fun onAddTodo() = Unit

            override fun onMarkPlanDone(id: Long) = Unit

            override fun onCancelPlan(id: Long) = Unit

            override fun onDeletePlan(id: Long) = Unit

            override fun onAddInsurance() = Unit

            override fun onEditInsurance(id: Long) = Unit

            override fun onToCalendar(item: PlannedMaintenanceEntity) = Unit

            override fun onEnableNotifications() = Unit

            override fun onOpenAppSettings() = Unit
        }

    private fun vehicle() =
        VehicleEntity(
            id = 1L,
            name = "Daily",
            make = "Toyota",
            model = "Corolla",
            createdAtEpochDay = 20_000,
        )

    private fun plannedItem(
        id: Long,
        title: String,
        dueEpochDay: Long? = null,
    ) = PlannedMaintenanceEntity(
        id = id,
        vehicleId = 1L,
        title = title,
        dueEpochDay = dueEpochDay,
        status = PlannedMaintenanceStatus.PLANNED,
    )

    private companion object {
        const val TIMEOUT_MILLIS = 30_000L
    }
}
