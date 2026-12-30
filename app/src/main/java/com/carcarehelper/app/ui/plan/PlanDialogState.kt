package com.carcarehelper.app.ui.plan

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue

/**
 * Which dialogs of the Plan tab are open. Null ids mean "that dialog is
 * closed"; 0 means "creating" (Room ids start at 1, so 0 targets no row).
 * Kept across configuration changes, so an open dialog survives a rotation.
 */
@Stable
internal class PlanDialogState {
    /** Null = policy editor closed, 0 = creating, >0 = editing that row. */
    var editingInsuranceId by mutableStateOf<Long?>(null)

    /** Null = plan form closed, 0 = creating a new plan, >0 = editing that row. */
    var planFormTarget by mutableStateOf<Long?>(null)

    /** Null = to-do form closed, 0 = creating a new task, >0 = editing that row. */
    var todoFormTarget by mutableStateOf<Long?>(null)

    /** Null = preset form closed, 0 = creating a new preset, >0 = editing it. */
    var presetFormTarget by mutableStateOf<Long?>(null)

    /** 0 = no part editor; the id is the part a reminder opened. */
    var editingPartId by mutableStateOf(0L)

    /** The key of the reminder the snooze calendar is open for; null = closed. */
    var snoozingReminderKey by mutableStateOf<String?>(null)

    /** 0 = no plan pending deletion; the id targets the confirm dialog. */
    var deletingPlanId by mutableStateOf(0L)

    /** 0 = no plan pending «Готово»; the id targets the replan-or-remove dialog. */
    var finishingPlanId by mutableStateOf(0L)

    companion object {
        val Saver: Saver<PlanDialogState, Any> =
            listSaver(
                save = {
                    listOf(
                        it.editingInsuranceId ?: NO_DIALOG,
                        it.planFormTarget ?: NO_DIALOG,
                        it.todoFormTarget ?: NO_DIALOG,
                        it.presetFormTarget ?: NO_DIALOG,
                        it.editingPartId,
                        it.snoozingReminderKey.orEmpty(),
                        it.deletingPlanId,
                        it.finishingPlanId,
                    )
                },
                restore = { saved ->
                    PlanDialogState().apply {
                        editingInsuranceId = restoreId(saved[0] as Long)
                        planFormTarget = restoreId(saved[1] as Long)
                        todoFormTarget = restoreId(saved[2] as Long)
                        presetFormTarget = restoreId(saved[3] as Long)
                        editingPartId = saved[4] as Long
                        snoozingReminderKey = (saved[5] as String).ifEmpty { null }
                        deletingPlanId = saved[6] as Long
                        finishingPlanId = saved[7] as Long
                    }
                },
            )

        /** Encodes "closed" for the nullable ids inside the saveable list. */
        private const val NO_DIALOG = -1L

        /** Reads one saved id back: [NO_DIALOG] means the dialog was closed. */
        private fun restoreId(saved: Long): Long? = saved.takeIf { it != NO_DIALOG }
    }
}
