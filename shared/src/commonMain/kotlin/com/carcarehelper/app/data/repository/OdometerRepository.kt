package com.carcarehelper.app.data.repository

import com.carcarehelper.app.data.db.dao.OdometerDao
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import kotlinx.coroutines.flow.Flow

/** Params for adding an odometer reading. */
data class OdometerEntryParams(
    val vehicleId: Long,
    val epochDay: Long,
    val km: Int,
    val note: String? = null,
)

/** Thin wrapper over [OdometerDao]; business rules live in the domain layer. */
class OdometerRepository(
    private val dao: OdometerDao,
) {
    suspend fun add(params: OdometerEntryParams): Long = dao.insert(params.toEntity())

    fun observeAllForVehicle(vehicleId: Long): Flow<List<OdometerEntryEntity>> = dao.observeAllForVehicle(vehicleId)

    /** All rows across vehicles (full-backup enumeration). */
    suspend fun getAll(): List<OdometerEntryEntity> = dao.getAll()

    suspend fun latestForVehicle(vehicleId: Long): OdometerEntryEntity? = dao.latestEntryForVehicle(vehicleId)

    suspend fun entriesBetween(
        vehicleId: Long,
        fromKm: Int,
        toKm: Int,
    ): List<OdometerEntryEntity> = dao.entriesBetween(vehicleId, fromKm, toKm)
}

private fun OdometerEntryParams.toEntity() =
    OdometerEntryEntity(
        vehicleId = vehicleId,
        epochDay = epochDay,
        km = km,
        note = note,
    )
