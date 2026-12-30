package com.carcarehelper.app.ui.plan

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.carcarehelper.app.R
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.data.db.entity.AttachmentEntity
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.data.db.entity.TodoItemEntity
import com.carcarehelper.app.ui.parts.DeleteConfirmDialog
import com.carcarehelper.app.ui.parts.PartFormDialog
import com.carcarehelper.app.ui.parts.PartFormMode
import com.carcarehelper.app.ui.timeline.formatNumber
import java.util.concurrent.TimeUnit

/**
 * Every dialog the Plan tab can show: the plan form (creating or editing,
 * with the preset form taking its place), the to-do form, the part editor and
 * the snooze calendar a reminder opens, the policy editor, the delete
 * confirm, the plan-finished replan-or-remove ask and the
 * notification-permission rationale. At most one of them is visible — the
 * [dialogs] targets decide which.
 */
@Composable
internal fun PlanTabDialogs(
    state: PlanUiState,
    dialogs: PlanDialogState,
    viewModel: PlanViewModel,
    insuranceAttachments: List<AttachmentEntity>,
    notificationGate: NotificationPermissionGate,
) {
    // The preset form takes the place of the plan form, so the two never
    // stack; once it is done the plan form — new or editing — returns.
    if (dialogs.presetFormTarget != null) {
        PresetEditorDialog(
            target = dialogs.presetFormTarget,
            presets = state.presets,
            onDone = { dialogs.presetFormTarget = null },
            onSavePreset = viewModel::savePreset,
            onDeletePreset = viewModel::deletePreset,
        )
    } else {
        PlanEditorDialog(
            target = dialogs.planFormTarget,
            plannedItems = state.plannedItems,
            presets = state.presets,
            callbacks =
                PlanFormCallbacks(
                    onDismiss = { dialogs.planFormTarget = null },
                    onSave = { input ->
                        dialogs.planFormTarget = null
                        viewModel.savePlan(input)
                    },
                    onRequestNewPreset = { dialogs.presetFormTarget = 0L },
                    onRequestEditPreset = { preset -> dialogs.presetFormTarget = preset.id },
                ),
        )
    }
    // The to-do form is independent of the plan/preset pair: a task editor on
    // its own target (0 = creating, >0 = editing the row).
    if (dialogs.todoFormTarget != null) {
        TodoEditorDialog(
            target = dialogs.todoFormTarget,
            todos = state.activeTodos + state.archivedTodos,
            onDismiss = { dialogs.todoFormTarget = null },
            onSave = { input ->
                dialogs.todoFormTarget = null
                viewModel.saveTodo(input)
            },
        )
    }
    val editedPart = state.parts.firstOrNull { it.id == dialogs.editingPartId && dialogs.editingPartId != 0L }
    if (editedPart != null && state.vehicle != null) {
        PartFormDialog(
            vehicleId = state.vehicle.id,
            defaultOdometerKm = state.currentOdometerKm,
            mode = PartFormMode.Edit(editedPart),
            onDismiss = { dialogs.editingPartId = 0L },
            onSave = { params ->
                dialogs.editingPartId = 0L
                viewModel.reminderControls.savePart(params)
            },
        )
    }
    val snoozed = state.reminders.firstOrNull { it.key == dialogs.snoozingReminderKey }
    if (snoozed != null) {
        ReminderSnoozeDialog(
            reminderName = snoozed.name,
            onDismiss = { dialogs.snoozingReminderKey = null },
            onConfirm = { untilEpochDay ->
                dialogs.snoozingReminderKey = null
                viewModel.reminderControls.snooze(snoozed, untilEpochDay)
            },
        )
    }
    if (dialogs.editingInsuranceId != null) {
        InsuranceEditorSection(
            editingInsuranceId = dialogs.editingInsuranceId,
            insurances = state.insurances,
            attachments = insuranceAttachments,
            viewModel = viewModel,
            onClose = {
                dialogs.editingInsuranceId = null
                viewModel.openInsuranceEditor(null)
            },
        )
    }
    if (dialogs.deletingPlanId != 0L) {
        DeleteConfirmDialog(
            text = stringResource(R.string.delete_confirm_text_plan),
            onDismiss = { dialogs.deletingPlanId = 0L },
            onConfirm = {
                viewModel.deletePlan(dialogs.deletingPlanId)
                dialogs.deletingPlanId = 0L
            },
        )
    }
    val finishingPlan =
        state.plannedItems.firstOrNull { it.id == dialogs.finishingPlanId && dialogs.finishingPlanId != 0L }
    if (finishingPlan != null) {
        PlanDoneDialog(
            planTitle = finishingPlan.title,
            onDismiss = { dialogs.finishingPlanId = 0L },
            onReplan = {
                dialogs.finishingPlanId = 0L
                viewModel.finishPlan(finishingPlan.id, replan = true)
            },
            onDelete = {
                dialogs.finishingPlanId = 0L
                viewModel.finishPlan(finishingPlan.id, replan = false)
            },
        )
    }
    if (notificationGate.showRationale) {
        NotificationRationaleDialog(
            onContinue = notificationGate.confirmRationale,
            onDismiss = notificationGate.dismissRationale,
        )
    }
}

/** Bridge between the tab screen and [PlanFormDialog] for the plan being created or edited. */
@Composable
private fun PlanEditorDialog(
    target: Long?,
    plannedItems: List<PlannedMaintenanceEntity>,
    presets: List<ServicePresetEntity>,
    callbacks: PlanFormCallbacks,
) {
    if (target == null) return
    PlanFormDialog(
        presets = presets,
        callbacks = callbacks,
        // A row that vanished meanwhile opens nothing; the target resets with the dismiss.
        editing = plannedItems.firstOrNull { item -> item.id == target },
    )
}

/** Bridge between the tab screen and [TodoFormDialog] for the open editor. */
@Composable
private fun TodoEditorDialog(
    target: Long?,
    todos: List<TodoItemEntity>,
    onDismiss: () -> Unit,
    onSave: (TodoFormInput) -> Unit,
) {
    if (target == null) return
    TodoFormDialog(
        onDismiss = onDismiss,
        onSave = onSave,
        // A row that vanished meanwhile opens nothing; the target resets with
        // the dismiss (0 targets no row, so it opens the new-task form).
        editing = todos.firstOrNull { todo -> todo.id == target },
    )
}

/** Bridge between the tab screen and [PresetFormDialog] for the open editor. */
@Composable
private fun PresetEditorDialog(
    target: Long?,
    presets: List<ServicePresetEntity>,
    onDone: () -> Unit,
    onSavePreset: (PresetFormInput) -> Unit,
    onDeletePreset: (Long) -> Unit,
) {
    if (target == null) return
    val editingPreset =
        target
            .takeIf { it > 0L }
            ?.let { id -> presets.firstOrNull { it.id == id } }
    PresetFormDialog(
        onDismiss = onDone,
        onConfirm = { input ->
            onDone()
            onSavePreset(input)
        },
        editing = editingPreset,
        onDelete = {
            editingPreset?.let { preset -> onDeletePreset(preset.id) }
            onDone()
        },
    )
}

/** Bridge between the tab screen and [InsuranceFormDialog] for the open editor. */
@Composable
private fun InsuranceEditorSection(
    editingInsuranceId: Long?,
    insurances: List<InsuranceEntity>,
    attachments: List<AttachmentEntity>,
    viewModel: PlanViewModel,
    onClose: () -> Unit,
) {
    if (editingInsuranceId == null) return
    val editingInsurance =
        editingInsuranceId
            .takeIf { it > 0L }
            ?.let { id -> insurances.firstOrNull { it.id == id } }
    InsuranceFormDialog(
        insurance = editingInsurance,
        attachments = attachments,
        actions =
            InsuranceFormActions(
                onDismiss = onClose,
                onSave = { input ->
                    viewModel.saveInsurance(editingInsurance?.id, input)
                    onClose()
                },
                onAttachFile = { uri ->
                    editingInsurance?.let { insurance ->
                        viewModel.attachInsuranceFile(insurance.id, uri)
                    }
                },
                onDelete = {
                    editingInsurance?.let { insurance -> viewModel.deleteInsurance(insurance.id) }
                    onClose()
                },
            ),
    )
}

/**
 * The Plan tab's actions. Every one only routes: to a view-model call, to a
 * dialog target or to the notification permission gate.
 */
internal fun planActions(
    state: PlanUiState,
    planViewModel: PlanViewModel,
    notificationGate: NotificationPermissionGate,
    context: Context,
    dialogs: PlanDialogState,
): PlanActions =
    object : PlanActions {
        override fun onAddPlan() {
            dialogs.planFormTarget = 0L
        }

        override fun onEditPlan(id: Long) {
            dialogs.planFormTarget = id
        }

        override fun onMarkPlanDone(id: Long) {
            // «Готово» asks first: replan the same works, or just remove them.
            dialogs.finishingPlanId = id
        }

        override fun onCancelPlan(id: Long) = planViewModel.cancelPlan(id)

        override fun onDeletePlan(id: Long) {
            dialogs.deletingPlanId = id
        }

        override fun onAddTodo() {
            dialogs.todoFormTarget = 0L
        }

        override fun onEditTodo(id: Long) {
            dialogs.todoFormTarget = id
        }

        override fun onCompleteTodo(id: Long) = planViewModel.setTodoCompleted(id, done = true)

        override fun onUnarchiveTodo(id: Long) = planViewModel.setTodoCompleted(id, done = false)

        override fun onDeleteTodo(id: Long) = planViewModel.deleteTodo(id)

        override fun onAddInsurance() {
            dialogs.editingInsuranceId = 0L
            planViewModel.openInsuranceEditor(null)
        }

        override fun onEditInsurance(id: Long) {
            dialogs.editingInsuranceId = id
            planViewModel.openInsuranceEditor(id)
        }

        override fun onToCalendar(item: PlannedMaintenanceEntity) =
            launchCalendarForItem(
                context = context,
                item = item,
                presets = state.presets,
            )

        override fun onEnableNotifications() = notificationGate.request()

        override fun onOpenAppSettings() = notificationGate.openAppSettings()

        override val reminder =
            object : ReminderActions {
                override fun onOpen(reminder: Reminder) {
                    // A reminder knows what it is about: a part opens its own
                    // card, a policy the insurance editor.
                    partIdOf(reminder)?.let { id ->
                        dialogs.editingPartId = id
                    } ?: insuranceIdOf(reminder)?.let { id ->
                        onEditInsurance(id)
                    }
                }

                override fun onSnooze(reminder: Reminder) {
                    dialogs.snoozingReminderKey = reminder.key
                }

                override fun onDismiss(reminder: Reminder) = planViewModel.reminderControls.dismiss(reminder)

                override fun onRestore(reminder: Reminder) = planViewModel.reminderControls.restore(reminder)
            }
    }

/**
 * Opens the system calendar app with a prefilled all-day event for the plan's
 * due date (no calendar permissions needed — the user saves the event there).
 */
private fun launchCalendarForItem(
    context: Context,
    item: PlannedMaintenanceEntity,
    presets: List<ServicePresetEntity>,
) {
    val dueEpochDay = item.dueEpochDay ?: return
    val preset = item.presetId?.let { presetId -> presets.firstOrNull { it.id == presetId } }
    val description =
        buildString {
            preset?.let { service ->
                append(service.name)
                service.contact?.takeIf(String::isNotBlank)?.let { append("\n").append(it) }
                service.address?.takeIf(String::isNotBlank)?.let { append("\n").append(it) }
                service.typicalWork?.takeIf(String::isNotBlank)?.let { append("\n").append(it) }
            }
            item.dueKm?.let { km ->
                append("\n").append(context.getString(R.string.plan_due_at_km, formatNumber(km)))
            }
            item.notes?.takeIf(String::isNotBlank)?.let { append("\n").append(it) }
        }.trim()
    val beginMillis = TimeUnit.DAYS.toMillis(dueEpochDay)
    val intent =
        Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, beginMillis + TimeUnit.DAYS.toMillis(1))
            .putExtra(CalendarContract.Events.TITLE, item.title)
            .putExtra(CalendarContract.Events.DESCRIPTION, description)
    // No calendar app installed (rare) — tell the user instead of crashing.
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, R.string.plan_no_calendar_app, Toast.LENGTH_SHORT).show()
    }
}

/** The part a reminder is about, or null for a policy reminder. */
private fun partIdOf(reminder: Reminder): Long? =
    reminder.subjectKey
        .takeIf { it.startsWith(PART_KEY_PREFIX) }
        ?.removePrefix(PART_KEY_PREFIX)
        ?.toLongOrNull()

private const val PART_KEY_PREFIX = "part:"
