package com.carcarehelper.app.ui.parts

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.TireSetStatus

/**
 * The part dialogs of the Parts tab. At most one part form is ever open — a
 * new part, the editor, or the replacement form that follows «Снять» — and
 * the removal dialog hands over to it.
 */
@Composable
internal fun PartDialogs(
    state: PartsUiState,
    dialogs: PartsDialogState,
    viewModel: PartsViewModel,
) {
    val vehicle = state.vehicle
    val formMode = dialogs.partFormMode(state)
    if (vehicle != null && formMode != null) {
        PartFormDialog(
            vehicleId = vehicle.id,
            defaultOdometerKm = state.currentOdometerKm,
            mode = formMode,
            onDismiss = dialogs::closePartForm,
            onSave = { params ->
                dialogs.closePartForm()
                viewModel.savePart(params)
            },
        )
    }

    val removalTarget = state.part(dialogs.removalTargetId)
    if (removalTarget != null) {
        PartRemovalDialog(
            part = removalTarget,
            defaultOdometerKm = state.currentOdometerKm,
            onDismiss = { dialogs.removalTargetId = PartsDialogState.NO_ID },
            onConfirm = { epochDay, odometerKm ->
                dialogs.removalTargetId = PartsDialogState.NO_ID
                viewModel.removePart(removalTarget.id, epochDay, odometerKm)
                dialogs.offerReplacementFor(removalTarget.id, epochDay, odometerKm)
            },
        )
    }

    if (dialogs.deletingPartId != PartsDialogState.NO_ID) {
        DeleteConfirmDialog(
            text = stringResource(R.string.delete_confirm_text_part),
            onDismiss = { dialogs.deletingPartId = PartsDialogState.NO_ID },
            onConfirm = {
                viewModel.deletePart(dialogs.deletingPartId)
                dialogs.deletingPartId = PartsDialogState.NO_ID
            },
        )
    }
}

/** The tire dialogs of the Parts tab: new set, the editor, install (a swap) and retire. */
@Composable
internal fun TireDialogs(
    state: PartsUiState,
    dialogs: PartsDialogState,
    viewModel: PartsViewModel,
) {
    val vehicle = state.vehicle
    val editTarget = state.tireSet(dialogs.editingTireSetId)
    if (editTarget != null) {
        TireSetFormDialog(
            vehicleId = editTarget.vehicleId,
            mode = TireSetFormMode.Edit(editTarget),
            onDismiss = dialogs::closeTireForm,
            onSave = { params ->
                dialogs.closeTireForm()
                viewModel.saveTireSet(params)
            },
        )
    } else if (dialogs.showTireForm && vehicle != null) {
        TireSetFormDialog(
            vehicleId = vehicle.id,
            mode = TireSetFormMode.New,
            onDismiss = dialogs::closeTireForm,
            onSave = { params ->
                dialogs.closeTireForm()
                viewModel.saveTireSet(params)
            },
        )
    }

    val installTarget = state.tireSet(dialogs.installTargetId)
    if (installTarget != null) {
        val setName = installTarget.displayName()
        val operationTitle = stringResource(R.string.tire_service_title, setName)
        TireInstallDialog(
            tireSetName = setName,
            defaultOdometerKm = state.currentOdometerKm,
            currentInstalledSetName =
                state.tireSets
                    .firstOrNull {
                        it.entity.status == TireSetStatus.INSTALLED && it.entity.id != installTarget.id
                    }?.entity
                    ?.displayName(),
            onDismiss = { dialogs.installTargetId = PartsDialogState.NO_ID },
            onConfirm = { epochDay, odometerKm, oldSetToStorage ->
                dialogs.installTargetId = PartsDialogState.NO_ID
                viewModel.installTireSet(
                    setId = installTarget.id,
                    epochDay = epochDay,
                    odometerKm = odometerKm,
                    operationTitle = operationTitle,
                    oldSetToStorage = oldSetToStorage,
                )
            },
        )
    }

    val retireTarget = state.tireSet(dialogs.retireTargetId)
    if (retireTarget != null) {
        TireRetireDialog(
            tireSetName = retireTarget.displayName(),
            onDismiss = { dialogs.retireTargetId = PartsDialogState.NO_ID },
            onConfirm = {
                dialogs.retireTargetId = PartsDialogState.NO_ID
                viewModel.retireTireSet(setId = retireTarget.id)
            },
        )
    }
}
