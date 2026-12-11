package com.carcarehelper.app.data.repository

import com.carcarehelper.app.data.db.dao.MaintenanceDao
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.OperationItemEntity

/**
 * The «ТО» write side ([OperationParams.isMaintenance]): saving such an event
 * is one Room transaction over two tables — the operation row, its works/
 * parts item rows and the wear reset of the vehicle's routine
 * (isRoutineService) ACTIVE parts (see [MaintenanceDao]).
 */
class MaintenanceRepository(
    private val dao: MaintenanceDao,
) {
    /**
     * Saves the «ТО» operation and returns its row id; every isRoutineService
     * part still ACTIVE on the vehicle restarts its install point from the
     * event's date and odometer, atomically with the save itself. The items'
     * real operationId is filled in by the DAO inside the transaction.
     */
    suspend fun saveMaintenance(params: OperationParams): Long =
        dao.saveMaintenanceAndResetRoutineParts(
            params.toEntity(),
            params.items.map { item -> item.toEntity(operationId = 0L) },
        )
}

private fun OperationParams.toEntity() =
    OperationEntity(
        id = id,
        vehicleId = vehicleId,
        epochDay = epochDay,
        odometerKm = odometerKm,
        category = category,
        title = title,
        details = details,
        partsCost = partsCost,
        laborCost = laborCost,
        totalCost = totalCost,
        place = place,
        comment = comment,
        isMaintenance = isMaintenance,
    )

/** The DAO fills the operationId in from the saved row (see MaintenanceDao). */
private fun OperationItemParams.toEntity(operationId: Long) =
    OperationItemEntity(
        operationId = operationId,
        kind = kind,
        name = name,
        cost = cost,
        sortOrder = sortOrder,
    )
