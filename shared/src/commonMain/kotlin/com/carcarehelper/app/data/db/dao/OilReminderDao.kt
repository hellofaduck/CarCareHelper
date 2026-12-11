package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.carcarehelper.app.data.db.entity.OilReminderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface OilReminderDao {
    @Upsert
    suspend fun upsert(reminder: OilReminderEntity)

    /** The car's reminder config; null means the reminder is off. */
    @Query("SELECT * FROM oil_reminder WHERE vehicleId = :vehicleId")
    fun observeForVehicle(vehicleId: Long): Flow<OilReminderEntity?>

    @Query("SELECT * FROM oil_reminder WHERE vehicleId = :vehicleId")
    suspend fun getForVehicle(vehicleId: Long): OilReminderEntity?

    /** Turns the reminder off: absent row = no reminder. */
    @Query("DELETE FROM oil_reminder WHERE vehicleId = :vehicleId")
    suspend fun deleteForVehicle(vehicleId: Long)

    /** All rows across vehicles (full-backup enumeration). */
    @Query("SELECT * FROM oil_reminder ORDER BY vehicleId")
    suspend fun getAllForBackup(): List<OilReminderEntity>
}
