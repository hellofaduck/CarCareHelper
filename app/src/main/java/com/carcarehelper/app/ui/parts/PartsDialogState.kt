package com.carcarehelper.app.ui.parts

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue

/**
 * Which dialogs of the Parts tab are open. Every id is [NO_ID] — "none" —
 * unless that dialog is showing (Room ids start at 1). Kept across
 * configuration changes, so an open dialog survives a rotation.
 */
@Stable
internal class PartsDialogState {
    var showPartForm by mutableStateOf(false)
    var showTireForm by mutableStateOf(false)
    var editingPartId by mutableStateOf(NO_ID)
    var removalTargetId by mutableStateOf(NO_ID)

    /** The part «Снять» just archived, while its replacement form is open. */
    var replacementSourceId by mutableStateOf(NO_ID)
    var replacementEpochDay by mutableStateOf(0L)
    var replacementOdometerKm by mutableStateOf(NO_ODOMETER)
    var installTargetId by mutableStateOf(NO_ID)
    var retireTargetId by mutableStateOf(NO_ID)
    var deletingPartId by mutableStateOf(NO_ID)

    /** The tire set being edited — any status, found across active and retired. */
    var editingTireSetId by mutableStateOf(NO_ID)

    /** Asks to take a part off the car for good. */
    fun requestRemoval(partId: Long) {
        removalTargetId = partId
    }

    /**
     * After «Снять» confirmed: the replacement form follows at the removal
     * point (no odometer when none was given).
     */
    fun offerReplacementFor(
        partId: Long,
        epochDay: Long,
        odometerKm: Int?,
    ) {
        replacementSourceId = partId
        replacementEpochDay = epochDay
        replacementOdometerKm = odometerKm ?: NO_ODOMETER
    }

    /** The part form — new, the editor or the replacement — closes as a whole. */
    fun closePartForm() {
        showPartForm = false
        editingPartId = NO_ID
        replacementSourceId = NO_ID
    }

    /** The tire form — new or the editor — closes as a whole. */
    fun closeTireForm() {
        showTireForm = false
        editingTireSetId = NO_ID
    }

    /** The part form to show, or null while none is open. */
    fun partFormMode(state: PartsUiState): PartFormMode? =
        when {
            showPartForm -> PartFormMode.New
            else -> {
                val edited = state.part(editingPartId)
                val source = state.part(replacementSourceId)
                when {
                    edited != null -> PartFormMode.Edit(edited)
                    source != null ->
                        PartFormMode.Replacement(
                            source = source,
                            installedEpochDay = replacementEpochDay,
                            installedKm = replacementOdometerKm.takeIf { it != NO_ODOMETER },
                        )
                    else -> null
                }
            }
        }

    /**
     * The screen's callbacks: each one only opens the dialog it names — except
     * «Сбросить износ», which has no dialog and goes straight to the view model.
     */
    fun contentActions(onResetWear: (Long) -> Unit): PartsContentActions =
        PartsContentActions(
            onAddPart = { showPartForm = true },
            onAddTireSet = { showTireForm = true },
            onInstallTireSet = { installTargetId = it },
            onRetireTireSet = { retireTargetId = it },
            onEditPart = { editingPartId = it },
            onEditTireSet = { editingTireSetId = it },
            onResetWear = onResetWear,
            onRemovePart = { requestRemoval(it) },
            onDeletePart = { deletingPartId = it },
        )

    companion object {
        /** "No such part/set": Room auto-generated ids start at 1. */
        const val NO_ID = 0L

        /** Stands in for "no odometer" in the saveable replacement odometer. */
        const val NO_ODOMETER = -1

        val Saver: Saver<PartsDialogState, Any> =
            listSaver(
                save = {
                    listOf(
                        it.showPartForm,
                        it.showTireForm,
                        it.editingPartId,
                        it.removalTargetId,
                        it.replacementSourceId,
                        it.replacementEpochDay,
                        it.replacementOdometerKm,
                        it.installTargetId,
                        it.retireTargetId,
                        it.deletingPartId,
                        it.editingTireSetId,
                    )
                },
                restore = { saved ->
                    PartsDialogState().apply {
                        showPartForm = saved[0] as Boolean
                        showTireForm = saved[1] as Boolean
                        editingPartId = saved[2] as Long
                        removalTargetId = saved[3] as Long
                        replacementSourceId = saved[4] as Long
                        replacementEpochDay = saved[5] as Long
                        replacementOdometerKm = saved[6] as Int
                        installTargetId = saved[7] as Long
                        retireTargetId = saved[8] as Long
                        deletingPartId = saved[9] as Long
                        editingTireSetId = saved[10] as Long
                    }
                },
            )
    }
}
