package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.carcarehelper.app.data.db.entity.OilCheckEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface OilCheckDao {
    @Insert
    suspend fun insert(check: OilCheckEntity): Long

    /** Newest first; among same-day checks the latest recorded comes first. */
    @Query("SELECT * FROM oil_checks WHERE vehicleId = :vehicleId ORDER BY epochDay DESC, id DESC")
    fun observeForVehicle(vehicleId: Long): Flow<List<OilCheckEntity>>

    /** The check the reminder interval counts from; null until the first one is recorded. */
    @Query(
        "SELECT * FROM oil_checks WHERE vehicleId = :vehicleId ORDER BY epochDay DESC, id DESC LIMIT 1",
    )
    suspend fun latestForVehicle(vehicleId: Long): OilCheckEntity?

    /** All rows across vehicles (full-backup enumeration). */
    @Query("SELECT * FROM oil_checks ORDER BY id")
    suspend fun getAllForBackup(): List<OilCheckEntity>

    /** Drops one mistyped check; the row's id never comes back. */
    @Query("DELETE FROM oil_checks WHERE id = :id")
    suspend fun deleteById(id: Long)
}
