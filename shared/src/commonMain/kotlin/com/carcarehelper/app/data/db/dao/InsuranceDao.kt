package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface InsuranceDao {
    @Upsert
    suspend fun upsert(insurance: InsuranceEntity): Long

    @Query("SELECT * FROM insurances WHERE vehicleId = :vehicleId ORDER BY endEpochDay ASC, id ASC")
    fun observeForVehicle(vehicleId: Long): Flow<List<InsuranceEntity>>

    /** The same rows as [observeForVehicle], as a plain read (delete-time cleanup). */
    @Query("SELECT * FROM insurances WHERE vehicleId = :vehicleId")
    suspend fun getForVehicle(vehicleId: Long): List<InsuranceEntity>

    /** All rows across vehicles (full-backup enumeration). */
    @Query("SELECT * FROM insurances ORDER BY id")
    suspend fun getAll(): List<InsuranceEntity>

    @Query("SELECT * FROM insurances WHERE id = :id")
    suspend fun getById(id: Long): InsuranceEntity?

    @Query("DELETE FROM insurances WHERE id = :id")
    suspend fun deleteById(id: Long)
}
