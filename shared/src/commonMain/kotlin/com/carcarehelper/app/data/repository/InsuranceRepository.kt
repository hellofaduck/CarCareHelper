package com.carcarehelper.app.data.repository

import com.carcarehelper.app.data.db.dao.InsuranceDao
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.InsuranceType
import kotlinx.coroutines.flow.Flow

/** Params for creating or updating an insurance policy; [id] == 0 inserts a new row. */
data class InsuranceParams(
    val id: Long = 0L,
    val vehicleId: Long,
    val type: InsuranceType,
    val customTypeLabel: String? = null,
    val insurer: String? = null,
    val policyNumber: String? = null,
    val startEpochDay: Long? = null,
    val endEpochDay: Long,
    val cost: Long? = null,
    val notes: String? = null,
)

/** Thin wrapper over [InsuranceDao]; expiry warnings live in the domain layer. */
class InsuranceRepository(
    private val dao: InsuranceDao,
) {
    suspend fun save(params: InsuranceParams): Long = dao.upsert(params.toEntity())

    fun observeForVehicle(vehicleId: Long): Flow<List<InsuranceEntity>> = dao.observeForVehicle(vehicleId)

    /** The same rows as [observeForVehicle], as a plain read (delete-time attachment cleanup). */
    suspend fun getForVehicle(vehicleId: Long): List<InsuranceEntity> = dao.getForVehicle(vehicleId)

    /** All rows across vehicles (full-backup enumeration). */
    suspend fun getAll(): List<InsuranceEntity> = dao.getAll()

    suspend fun getById(id: Long): InsuranceEntity? = dao.getById(id)

    suspend fun deleteById(id: Long) = dao.deleteById(id)
}

private fun InsuranceParams.toEntity() =
    InsuranceEntity(
        id = id,
        vehicleId = vehicleId,
        type = type,
        customTypeLabel = customTypeLabel,
        insurer = insurer,
        policyNumber = policyNumber,
        startEpochDay = startEpochDay,
        endEpochDay = endEpochDay,
        cost = cost,
        notes = notes,
    )
