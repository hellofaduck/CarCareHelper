package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ServicePresetDao {
    @Upsert
    suspend fun upsert(preset: ServicePresetEntity): Long

    @Query("SELECT * FROM service_presets ORDER BY name ASC, id ASC")
    fun observeAll(): Flow<List<ServicePresetEntity>>

    /** All rows (full-backup enumeration). */
    @Query("SELECT * FROM service_presets ORDER BY id ASC")
    suspend fun getAll(): List<ServicePresetEntity>

    @Query("SELECT * FROM service_presets WHERE id = :id")
    suspend fun getById(id: Long): ServicePresetEntity?

    @Query("DELETE FROM service_presets WHERE id = :id")
    suspend fun deleteById(id: Long)
}
