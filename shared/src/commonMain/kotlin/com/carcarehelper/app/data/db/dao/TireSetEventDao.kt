package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.carcarehelper.app.data.db.entity.TireSetEventEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TireSetEventDao {
    @Insert
    suspend fun insert(event: TireSetEventEntity): Long

    @Insert
    suspend fun insertAll(events: List<TireSetEventEntity>)

    /** Replacing a set's history goes through delete + insertAll, in this order. */
    @Query("DELETE FROM tire_set_events WHERE tireSetId = :tireSetId")
    suspend fun deleteForTireSet(tireSetId: Long)

    /** Chronological, installs before removals on the same day (insert order, see id). */
    @Query("SELECT * FROM tire_set_events WHERE tireSetId = :tireSetId ORDER BY epochDay, id")
    suspend fun getForTireSet(tireSetId: Long): List<TireSetEventEntity>

    /** Every install/remove point of one car's sets, in chronological order. */
    @Query(
        "SELECT tire_set_events.* FROM tire_set_events " +
            "INNER JOIN tire_sets ON tire_sets.id = tire_set_events.tireSetId " +
            "WHERE tire_sets.vehicleId = :vehicleId " +
            "ORDER BY tire_set_events.epochDay, tire_set_events.id",
    )
    fun observeForVehicle(vehicleId: Long): Flow<List<TireSetEventEntity>>

    /** All rows across vehicles (full-backup enumeration). */
    @Query("SELECT * FROM tire_set_events ORDER BY id")
    suspend fun getAll(): List<TireSetEventEntity>
}
