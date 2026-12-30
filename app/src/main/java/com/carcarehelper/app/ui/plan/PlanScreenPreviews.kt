package com.carcarehelper.app.ui.plan

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.core.wear.WearThreshold
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.InsuranceTypeNames
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.time.LocalDate

/** Previews of [PlanContent]: light, dark, Russian locale, large font. */

private val NO_OP_ACTIONS =
    object : PlanActions {
        override fun onAddPlan() = Unit

        override fun onAddTodo() = Unit

        override fun onMarkPlanDone(ignored: Long) = Unit

        override fun onCancelPlan(ignored: Long) = Unit

        override fun onDeletePlan(ignored: Long) = Unit

        override fun onAddInsurance() = Unit

        override fun onEditInsurance(ignored: Long) = Unit

        override fun onToCalendar(ignored: PlannedMaintenanceEntity) = Unit

        override fun onEnableNotifications() = Unit

        override fun onOpenAppSettings() = Unit
    }

private val PREVIEW_VEHICLE =
    VehicleEntity(
        id = 1L,
        name = "Daily",
        make = "Toyota",
        model = "Corolla",
        year = 2019,
        createdAtEpochDay = 20_000,
    )

private val PREVIEW_STATE =
    PlanUiState(
        initialLoading = false,
        vehicle = PREVIEW_VEHICLE,
        reminders =
            listOf(
                Reminder(
                    key = "part:1:APPROACHING",
                    name = "Engine oil",
                    threshold = WearThreshold.APPROACHING,
                    level = null,
                    dueAtEpochDay = 20_950,
                    dueAtKm = 130_000,
                ),
                Reminder(
                    key = "insurance:1:14",
                    name = "ОСАГО",
                    threshold = null,
                    level = "14",
                    dueAtEpochDay = 20_965,
                    dueAtKm = null,
                ),
            ),
        insurances =
            listOf(
                InsuranceEntity(
                    id = 1L,
                    vehicleId = 1L,
                    typeName = InsuranceTypeNames.OSAGO,
                    insurer = "Ингосстрах",
                    policyNumber = "ХХХ 0123456789",
                    endEpochDay = 20_965,
                ),
            ),
        plannedItems =
            listOf(
                PlannedMaintenanceEntity(
                    id = 1L,
                    vehicleId = 1L,
                    presetId = 1L,
                    title = "ТО-5",
                    dueEpochDay = 20_970,
                    dueKm = 130_000,
                    status = PlannedMaintenanceStatus.PLANNED,
                ),
            ),
        cancelledItems =
            listOf(
                PlannedMaintenanceEntity(
                    id = 2L,
                    vehicleId = 1L,
                    title = "Замена салонного фильтра",
                    dueEpochDay = 20_980,
                    dueKm = 135_000,
                    status = PlannedMaintenanceStatus.CANCELLED,
                    notes = "Передумал — машина продаётся",
                ),
            ),
        presets =
            listOf(
                ServicePresetEntity(
                    id = 1L,
                    name = "Гараж на Садовой",
                    contact = "+7 900 000-00-00",
                ),
            ),
    )

@Preview(showBackground = true)
@Composable
private fun PlanContentPreview() {
    CarCareHelperTheme {
        PlanContent(state = PREVIEW_STATE, actions = NO_OP_ACTIONS)
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PlanContentDarkPreview() {
    CarCareHelperTheme {
        PlanContent(state = PREVIEW_STATE, actions = NO_OP_ACTIONS)
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun PlanContentRuPreview() {
    CarCareHelperTheme {
        PlanContent(state = PREVIEW_STATE, actions = NO_OP_ACTIONS)
    }
}

@Preview(showBackground = true, fontScale = 1.3f)
@Composable
private fun PlanContentLargeFontPreview() {
    CarCareHelperTheme {
        PlanContent(state = PREVIEW_STATE, actions = NO_OP_ACTIONS)
    }
}

@Preview(showBackground = true)
@Composable
private fun ReminderCardPreview() {
    CarCareHelperTheme {
        ReminderCard(
            reminder =
                Reminder(
                    key = "part:1:APPROACHING",
                    name = "Engine oil",
                    threshold = WearThreshold.APPROACHING,
                    level = null,
                    dueAtEpochDay = 20_950,
                    dueAtKm = 130_000,
                ),
            insuranceDisplayName = null,
            actions = ReminderCardActions(onOpen = {}, onSnooze = {}, onDismiss = {}),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PlannedItemCardPreview() {
    CarCareHelperTheme {
        PlannedItemCard(
            item =
                PlannedMaintenanceEntity(
                    id = 1L,
                    vehicleId = 1L,
                    presetId = 1L,
                    title = "ТО-5",
                    dueEpochDay = 20_965,
                    dueKm = 130_000,
                    status = PlannedMaintenanceStatus.PLANNED,
                    notes = "Фильтры закуплены",
                ),
            actions =
                PlannedItemActions(
                    onMarkDone = {},
                    onCancel = {},
                    onToCalendar = {},
                    onDelete = {},
                ),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun CancelledPlansSectionPreview() {
    CarCareHelperTheme {
        CancelledPlansSection(
            items =
                listOf(
                    PlannedMaintenanceEntity(
                        id = 2L,
                        vehicleId = 1L,
                        title = "Замена салонного фильтра",
                        dueEpochDay = 20_980,
                        dueKm = 135_000,
                        status = PlannedMaintenanceStatus.CANCELLED,
                    ),
                ),
            onDelete = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun InsuranceListItemPreview() {
    CarCareHelperTheme {
        InsuranceListItem(
            insurance =
                InsuranceEntity(
                    id = 1L,
                    vehicleId = 1L,
                    typeName = InsuranceTypeNames.OSAGO,
                    insurer = "Ингосстрах",
                    policyNumber = "ХХХ 0123456789",
                    endEpochDay = LocalDate.now().toEpochDay() + 12,
                ),
            onClick = {},
        )
    }
}
