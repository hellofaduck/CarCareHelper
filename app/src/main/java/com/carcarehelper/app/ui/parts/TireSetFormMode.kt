package com.carcarehelper.app.ui.parts

import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.repository.TireSetParams

/** What [TireSetFormDialog] starts from. */
internal sealed interface TireSetFormMode {
    /** An empty form: a fresh set that starts in AWAITING (in storage). */
    data object New : TireSetFormMode

    /** The stored row; identity fields and the lifecycle stay open for correction. */
    data class Edit(
        val tireSet: TireSetEntity,
    ) : TireSetFormMode
}

/** The row each mode starts from. */
internal fun TireSetFormMode.initialParams(vehicleId: Long): TireSetParams =
    when (this) {
        TireSetFormMode.New ->
            TireSetParams(
                vehicleId = vehicleId,
                brand = "",
                season = TireSeason.SUMMER,
                status = TireSetStatus.AWAITING,
            )
        is TireSetFormMode.Edit -> tireSet.toParams()
    }

/**
 * The editable fields of a stored set, in the repository's shape. The install
 * and removal points ride along unchanged so the save rewrites only identity
 * fields — and with no [TireSetParams.history], the recorded tire_set_events
 * of the set stay exactly as they are.
 */
internal fun TireSetEntity.toParams(): TireSetParams =
    TireSetParams(
        id = id,
        vehicleId = vehicleId,
        brand = brand,
        model = model,
        size = size,
        season = season,
        status = status,
        installedEpochDay = installedEpochDay,
        installedKm = installedKm,
        removedEpochDay = removedEpochDay,
        removedKm = removedKm,
        notes = notes,
    )
