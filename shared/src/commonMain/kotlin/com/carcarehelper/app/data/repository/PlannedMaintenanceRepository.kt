package com.carcarehelper.app.data.repository

import com.carcarehelper.app.data.db.dao.PlannedMaintenanceDao
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import kotlinx.coroutines.flow.Flow

/** Params for creating or updating a planned item; [id] == 0 inserts a new row. */
data class PlannedMaintenanceParams(
    val id: Long = 0L,
    val vehicleId: Long,
    val presetId: Long? = null,
    val title: String,
    val dueEpochDay: Long? = null,
    val dueKm: Int? = null,
    val status: PlannedMaintenanceStatus = PlannedMaintenanceStatus.PLANNED,
    val notes: String? = null,
)

/** Thin wrapper over [PlannedMaintenanceDao]; due-soon logic lives in the domain layer. */
class PlannedMaintenanceRepository(
    private val dao: PlannedMaintenanceDao,
) {
    suspend fun save(params: PlannedMaintenanceParams): Long = dao.upsert(params.toEntity())

    fun observeOpenForVehicle(vehicleId: Long): Flow<List<PlannedMaintenanceEntity>> =
        dao.observeOpenForVehicle(vehicleId)

    /** Cancelled plans of one car — the hidden section of the plan list. */
    fun observeCancelledForVehicle(vehicleId: Long): Flow<List<PlannedMaintenanceEntity>> =
        dao.observeCancelledForVehicle(vehicleId)

    /** All rows across vehicles (full-backup enumeration). */
    suspend fun getAll(): List<PlannedMaintenanceEntity> = dao.getAll()

    suspend fun setStatus(
        id: Long,
        status: PlannedMaintenanceStatus,
    ) = dao.setStatus(id, status)

    suspend fun deleteById(id: Long) = dao.deleteById(id)
}

private fun PlannedMaintenanceParams.toEntity() =
    PlannedMaintenanceEntity(
        id = id,
        vehicleId = vehicleId,
        presetId = presetId,
        title = title,
        dueEpochDay = dueEpochDay,
        dueKm = dueKm,
        status = status,
        notes = notes,
    )
