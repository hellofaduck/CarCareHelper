package com.carcarehelper.app.data.repository

import com.carcarehelper.app.data.db.dao.PartDao
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import kotlinx.coroutines.flow.Flow

/** Params for creating or updating a part; [id] == 0 inserts a new row. */
data class PartParams(
    val id: Long = 0L,
    val vehicleId: Long,
    val name: String,
    val tag: String? = null,
    val installedEpochDay: Long,
    val installedKm: Int? = null,
    val intervalKm: Int? = null,
    val intervalMonths: Int? = null,
    val status: PartStatus = PartStatus.ACTIVE,
    val operationId: Long? = null,
    val notes: String? = null,
    /** Set once the part came off the car; an edit of an archived part passes them back unchanged. */
    val removedEpochDay: Long? = null,
    val removedKm: Int? = null,
    /**
     * «Часть ТО»: the part belongs to the vehicle's standard maintenance
     * routine, so a «ТО» timeline event restarts its wear baseline.
     */
    val isRoutineService: Boolean = false,
)

/** Thin wrapper over [PartDao]; wear math lives in the domain layer (core/wear). */
class PartRepository(
    private val dao: PartDao,
) {
    suspend fun save(params: PartParams): Long = dao.upsert(params.toEntity())

    fun observeActiveForVehicle(vehicleId: Long): Flow<List<PartEntity>> = dao.observeActiveForVehicle(vehicleId)

    /** All rows of one vehicle across statuses: active parts plus replaced/removed history. */
    fun observeAllForVehicle(vehicleId: Long): Flow<List<PartEntity>> = dao.observeAllForVehicle(vehicleId)

    /** All rows across vehicles and statuses (full-backup enumeration). */
    suspend fun getAll(): List<PartEntity> = dao.getAll()

    suspend fun markStatus(
        id: Long,
        status: PartStatus,
    ) = dao.markStatus(id, status)

    /** Takes the part off the car, keeping when and at what odometer it happened. */
    suspend fun markRemoved(
        id: Long,
        status: PartStatus,
        removedEpochDay: Long,
        removedKm: Int?,
    ) = dao.markStatusAndRemoval(id, status, removedEpochDay, removedKm)

    suspend fun getById(id: Long): PartEntity? = dao.getById(id)

    /**
     * Deletes a row outright. ACTIVE parts must not be deleted this way — their
     * install point feeds the wear math — so callers guard on status (the UI
     * only offers this action for REPLACED/REMOVED parts).
     */
    suspend fun deleteById(id: Long) = dao.deleteById(id)

    /** «Сбросить износ»: services the part in place — its wear counts from the new install point. */
    suspend fun resetWear(
        id: Long,
        installedEpochDay: Long,
        installedKm: Int?,
    ) = dao.markServiced(id, installedEpochDay, installedKm)
}

private fun PartParams.toEntity() =
    PartEntity(
        id = id,
        vehicleId = vehicleId,
        name = name,
        tag = tag,
        installedEpochDay = installedEpochDay,
        installedKm = installedKm,
        intervalKm = intervalKm,
        intervalMonths = intervalMonths,
        status = status,
        removedEpochDay = removedEpochDay,
        removedKm = removedKm,
        operationId = operationId,
        notes = notes,
        isRoutineService = isRoutineService,
    )
