package com.carcarehelper.app.ui.plan

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.ui.timeline.formatEpochDay
import com.carcarehelper.app.ui.timeline.formatNumber
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The plan card's display half (iOS PlanCardRow parity): the due line reads
 * "due <date> · due at <km>", the days-left countdown shows only while the
 * plan has a due date and is not already overdue, the notes render as a
 * secondary line — and the preset/service name stays off the card.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanCardDisplayTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val today = LocalDate.now()

    @Test
    fun card_showsDaysLeft_whileDateAheadAndNotOverdue() {
        setCard(plannedItem("Скорое ТО", dueEpochDay = today.plusDays(10).toEpochDay()))

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Days left: 10").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Days left: 10").assertIsDisplayed()
    }

    @Test
    fun card_suppressesDaysLeft_whenOverdueByKm_withDateStillAhead() {
        // The odometer reached the due km; the date is weeks away. The chip
        // says «Overdue», so a positive countdown must not contradict it.
        setCard(
            plannedItem(
                "По пробегу",
                dueEpochDay = today.plusDays(30).toEpochDay(),
                dueKm = 150_000,
            ),
            currentOdometerKm = 150_000,
        )

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Overdue").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Overdue").assertIsDisplayed()
        composeRule.onNodeWithText("Days left: 30").assertDoesNotExist()
    }

    @Test
    fun card_suppressesDaysLeft_whenNoDueDate() {
        // A km-only plan far from its due reading: no date, nothing to count.
        setCard(plannedItem("По пробегу", dueKm = 250_000))

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("По пробегу").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("due at ${formatNumber(250_000)} km").assertIsDisplayed()
        composeRule.onNodeWithText("Days left: 30").assertDoesNotExist()
    }

    @Test
    fun planContent_dueLineReadsDueDateAndKm_withoutPresetName() {
        val state =
            PlanUiState(
                initialLoading = false,
                vehicle = vehicle(),
                plannedItems =
                    listOf(
                        plannedItem(
                            "ТО-5",
                            dueEpochDay = today.plusDays(10).toEpochDay(),
                            dueKm = 150_000,
                            notes = "  Фильтры закуплены  ",
                        ).copy(presetId = 1L),
                    ),
                presets = listOf(ServicePresetEntity(id = 1L, name = "Гараж на Садовой")),
            )
        composeRule.setContent {
            CarCareHelperTheme {
                PlanContent(state = state, actions = noOpActions())
            }
        }

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("ТО-5").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("ТО-5"))
        val dueLine =
            "due ${formatEpochDay(today.plusDays(10).toEpochDay())} · due at ${formatNumber(150_000)} km"
        composeRule.onNodeWithText(dueLine).assertIsDisplayed()
        // The preset/service name stays off the card (iOS parity)…
        composeRule.onNodeWithText("Гараж на Садовой").assertDoesNotExist()
        // …the trimmed notes render as a secondary line…
        composeRule.onNodeWithText("Фильтры закуплены").assertIsDisplayed()
        // …and the countdown accompanies a not-yet-overdue dated plan.
        composeRule.onNodeWithText("Days left: 10").assertIsDisplayed()
    }

    private fun setCard(
        item: PlannedMaintenanceEntity,
        currentOdometerKm: Int? = null,
    ) {
        composeRule.setContent {
            CarCareHelperTheme {
                PlannedItemCard(
                    item = item,
                    actions =
                        PlannedItemActions(
                            onMarkDone = {},
                            onCancel = {},
                            onToCalendar = {},
                            onDelete = {},
                        ),
                    currentOdometerKm = currentOdometerKm,
                )
            }
        }
    }

    private fun noOpActions(): PlanActions =
        object : PlanActions {
            override fun onAddPlan() = Unit

            override fun onAddTodo() = Unit

            override fun onEditPlan(id: Long) = Unit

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
        title: String,
        dueEpochDay: Long? = null,
        dueKm: Int? = null,
        notes: String? = null,
    ) = PlannedMaintenanceEntity(
        id = 1L,
        vehicleId = 1L,
        title = title,
        dueEpochDay = dueEpochDay,
        dueKm = dueKm,
        notes = notes,
        status = PlannedMaintenanceStatus.PLANNED,
    )

    private companion object {
        const val TIMEOUT_MILLIS = 30_000L
    }
}
