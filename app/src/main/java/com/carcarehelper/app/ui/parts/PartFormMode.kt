package com.carcarehelper.app.ui.parts

import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.repository.PartParams
import java.time.LocalDate

/** What [PartFormDialog] starts from. */
internal sealed interface PartFormMode {
    /** An empty form: install date today, install odometer the current reading. */
    data object New : PartFormMode

    /** The stored row, every field open for editing. */
    data class Edit(
        val part: PartEntity,
    ) : PartFormMode

    /**
     * A same-type replacement for [source]: its name, tag and service life as
     * the template, installed where the source came off.
     */
    data class Replacement(
        val source: PartEntity,
        val installedEpochDay: Long,
        val installedKm: Int?,
    ) : PartFormMode
}

/** The row each mode starts from. */
internal fun PartFormMode.initialParams(
    vehicleId: Long,
    defaultOdometerKm: Int?,
    today: LocalDate,
): PartParams =
    when (this) {
        PartFormMode.New ->
            PartParams(
                vehicleId = vehicleId,
                name = "",
                installedEpochDay = today.toEpochDay(),
                installedKm = defaultOdometerKm,
            )
        is PartFormMode.Edit -> part.toParams()
        is PartFormMode.Replacement -> source.asReplacementInstalledAt(installedEpochDay, installedKm)
    }

/** The editable fields of a stored part, in the repository's shape. */
internal fun PartEntity.toParams(): PartParams =
    PartParams(
        id = id,
        vehicleId = vehicleId,
        name = name,
        tag = tag,
        installedEpochDay = installedEpochDay,
        installedKm = installedKm,
        intervalKm = intervalKm,
        intervalMonths = intervalMonths,
        status = status,
        operationId = operationId,
        notes = notes,
        removedEpochDay = removedEpochDay,
        removedKm = removedKm,
        isRoutineService = isRoutineService,
    )
