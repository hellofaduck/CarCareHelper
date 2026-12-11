package com.carcarehelper.app.data.repository

import com.carcarehelper.app.data.db.dao.VehicleDao
import com.carcarehelper.app.data.db.entity.VehicleEntity
import kotlinx.coroutines.flow.Flow

/** Params for creating or updating a vehicle; [id] == 0 inserts a new row. */
data class VehicleParams(
    val id: Long = 0L,
    val name: String,
    val make: String,
    val model: String,
    val year: Int? = null,
    val vin: String? = null,
    val stsNumber: String? = null,
    val createdAtEpochDay: Long,
)

/** Thin wrapper over [VehicleDao]; business rules live in the domain layer. */
class VehicleRepository(
    private val dao: VehicleDao,
) {
    suspend fun save(params: VehicleParams): Long = dao.upsert(params.toEntity())

    fun observeAll(): Flow<List<VehicleEntity>> = dao.observeAll()

    /** All rows (full-backup enumeration). */
    suspend fun getAll(): List<VehicleEntity> = dao.getAll()

    suspend fun getById(id: Long): VehicleEntity? = dao.getById(id)

    /**
     * NOTE: no UI path calls this — vehicle deletion is deliberately out of
     * scope. Every child row (operations, parts, tires, plans, insurances)
     * cascades on delete, so one tap would wipe the car's whole history; a
     * proper flow needs an explicit "delete everything" confirmation, backup
     * reminders, or soft-delete archiving first.
     */
    suspend fun deleteById(id: Long) = dao.deleteById(id)
}

private fun VehicleParams.toEntity() =
    VehicleEntity(
        id = id,
        name = name,
        make = make,
        model = model,
        year = year,
        vin = vin,
        stsNumber = stsNumber,
        createdAtEpochDay = createdAtEpochDay,
    )
