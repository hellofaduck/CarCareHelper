package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface TireSetDao {
    @Upsert
    suspend fun upsert(tireSet: TireSetEntity): Long

    @Query("SELECT * FROM tire_sets WHERE vehicleId = :vehicleId ORDER BY id")
    fun observeForVehicle(vehicleId: Long): Flow<List<TireSetEntity>>

    /** All rows across vehicles (full-backup enumeration). */
    @Query("SELECT * FROM tire_sets ORDER BY id")
    suspend fun getAll(): List<TireSetEntity>

    @Query("UPDATE tire_sets SET status = :status WHERE id = :id")
    suspend fun setStatus(
        id: Long,
        status: TireSetStatus,
    )

    /**
     * Status change that also records when the set came off the car (swap or
     * retire-from-car): [removedEpochDay]/[removedKm] are the removal day and
     * odometer. Re-mounting goes through [upsert] instead, which rewrites the
     * whole row and clears the removal columns.
     */
    @Query(
        "UPDATE tire_sets SET status = :status, removedEpochDay = :removedEpochDay, " +
            "removedKm = :removedKm WHERE id = :id",
    )
    suspend fun setStatusAndRemoval(
        id: Long,
        status: TireSetStatus,
        removedEpochDay: Long?,
        removedKm: Int?,
    )

    /** Opens a new installed span on the row: fresh install point, no removal point. */
    @Query(
        "UPDATE tire_sets SET installedEpochDay = :epochDay, installedKm = :km, " +
            "removedEpochDay = NULL, removedKm = NULL WHERE id = :id",
    )
    suspend fun setInstallPoint(
        id: Long,
        epochDay: Long,
        km: Int?,
    )

    @Query("SELECT * FROM tire_sets WHERE vehicleId = :vehicleId AND status = 'INSTALLED'")
    suspend fun getInstalledForVehicle(vehicleId: Long): List<TireSetEntity>

    @Query("SELECT * FROM tire_sets WHERE id = :id")
    suspend fun getById(id: Long): TireSetEntity?
}
