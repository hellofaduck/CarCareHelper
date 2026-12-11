package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface OdometerDao {
    @Insert
    suspend fun insert(entry: OdometerEntryEntity): Long

    @Query("SELECT * FROM odometer_entries WHERE vehicleId = :vehicleId ORDER BY epochDay DESC, id DESC")
    fun observeAllForVehicle(vehicleId: Long): Flow<List<OdometerEntryEntity>>

    /** All rows across vehicles (full-backup enumeration). */
    @Query("SELECT * FROM odometer_entries ORDER BY id")
    suspend fun getAll(): List<OdometerEntryEntity>

    @Query("SELECT * FROM odometer_entries WHERE vehicleId = :vehicleId ORDER BY epochDay DESC, id DESC LIMIT 1")
    suspend fun latestEntryForVehicle(vehicleId: Long): OdometerEntryEntity?

    @Query(
        "SELECT * FROM odometer_entries WHERE vehicleId = :vehicleId AND km BETWEEN :fromKm AND :toKm " +
            "ORDER BY km ASC, id ASC",
    )
    suspend fun entriesBetween(
        vehicleId: Long,
        fromKm: Int,
        toKm: Int,
    ): List<OdometerEntryEntity>
}
