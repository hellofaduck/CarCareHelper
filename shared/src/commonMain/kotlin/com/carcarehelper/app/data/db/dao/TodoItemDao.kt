package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.carcarehelper.app.data.db.entity.TodoItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TodoItemDao {
    @Upsert
    suspend fun upsert(item: TodoItemEntity): Long

    /** Active (not yet completed) to-dos of one car, oldest first. */
    @Query("SELECT * FROM todo_items WHERE vehicleId = :vehicleId AND completedAtEpochDay IS NULL ORDER BY id")
    fun observeActiveForVehicle(vehicleId: Long): Flow<List<TodoItemEntity>>

    /** Archived (completed) to-dos of one car — newest completion first. */
    @Query(
        "SELECT * FROM todo_items WHERE vehicleId = :vehicleId AND completedAtEpochDay IS NOT NULL " +
            "ORDER BY completedAtEpochDay DESC, id DESC",
    )
    fun observeArchivedForVehicle(vehicleId: Long): Flow<List<TodoItemEntity>>

    /** Non-null archives the item, null un-archives it back to the active list. */
    @Query("UPDATE todo_items SET completedAtEpochDay = :completedAtEpochDay WHERE id = :id")
    suspend fun setCompletedAt(
        id: Long,
        completedAtEpochDay: Long?,
    )

    @Query("DELETE FROM todo_items WHERE id = :id")
    suspend fun deleteById(id: Long)
}
