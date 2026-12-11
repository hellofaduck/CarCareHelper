package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface PlannedMaintenanceDao {
    @Upsert
    suspend fun upsert(item: PlannedMaintenanceEntity): Long

    @Query("SELECT * FROM planned_maintenance WHERE vehicleId = :vehicleId AND status = 'PLANNED' ORDER BY id")
    fun observeOpenForVehicle(vehicleId: Long): Flow<List<PlannedMaintenanceEntity>>

    /** Cancelled plans of one car — the hidden section of the plan list. */
    @Query("SELECT * FROM planned_maintenance WHERE vehicleId = :vehicleId AND status = 'CANCELLED' ORDER BY id")
    fun observeCancelledForVehicle(vehicleId: Long): Flow<List<PlannedMaintenanceEntity>>

    /** All rows across vehicles (full-backup enumeration). */
    @Query("SELECT * FROM planned_maintenance ORDER BY id")
    suspend fun getAll(): List<PlannedMaintenanceEntity>

    @Query("UPDATE planned_maintenance SET status = :status WHERE id = :id")
    suspend fun setStatus(
        id: Long,
        status: PlannedMaintenanceStatus,
    )

    @Query("DELETE FROM planned_maintenance WHERE id = :id")
    suspend fun deleteById(id: Long)
}
