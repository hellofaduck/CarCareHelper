package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface PartDao {
    @Upsert
    suspend fun upsert(part: PartEntity): Long

    @Query("SELECT * FROM parts WHERE vehicleId = :vehicleId AND status = 'ACTIVE' ORDER BY id")
    fun observeActiveForVehicle(vehicleId: Long): Flow<List<PartEntity>>

    /** All rows of one vehicle across statuses: active parts plus replaced/removed history. */
    @Query("SELECT * FROM parts WHERE vehicleId = :vehicleId ORDER BY id")
    fun observeAllForVehicle(vehicleId: Long): Flow<List<PartEntity>>

    /** All rows across vehicles and statuses (full-backup enumeration). */
    @Query("SELECT * FROM parts ORDER BY id")
    suspend fun getAll(): List<PartEntity>

    /**
     * Hard delete. Only safe for non-ACTIVE rows: an installed part carries the
     * wear-history baseline (installed km/date) — deleting it would corrupt the
     * interval math. ACTIVE parts leave the lifecycle via markStatus instead.
     */
    @Query("DELETE FROM parts WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE parts SET status = :status WHERE id = :id")
    suspend fun markStatus(
        id: Long,
        status: PartStatus,
    )

    /**
     * Takes the part off the car: the new status plus the removal day and
     * odometer, kept next to the install point as its wear history.
     */
    @Query(
        "UPDATE parts SET status = :status, removedEpochDay = :removedEpochDay, removedKm = :removedKm WHERE id = :id",
    )
    suspend fun markStatusAndRemoval(
        id: Long,
        status: PartStatus,
        removedEpochDay: Long,
        removedKm: Int?,
    )

    /**
     * «Сбросить износ»: the row stays on the car (ACTIVE) and restarts its
     * service life from a new install point — nothing is archived.
     */
    @Query("UPDATE parts SET installedEpochDay = :installedEpochDay, installedKm = :installedKm WHERE id = :id")
    suspend fun markServiced(
        id: Long,
        installedEpochDay: Long,
        installedKm: Int?,
    )

    @Query("SELECT * FROM parts WHERE id = :id")
    suspend fun getById(id: Long): PartEntity?
}
