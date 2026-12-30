package com.carcarehelper.app.data.repository

import com.carcarehelper.app.data.db.dao.TodoItemDao
import com.carcarehelper.app.data.db.entity.TodoItemEntity
import kotlinx.coroutines.flow.Flow

/**
 * Params for creating or updating a personal to-do; [id] == 0 inserts a new
 * row. [createdAtEpochDay] is caller-supplied like
 * [AttachmentParams.createdAtEpochDay]; update paths pass the row's original
 * value.
 */
data class TodoItemParams(
    val id: Long = 0L,
    val vehicleId: Long,
    val title: String,
    val note: String? = null,
    val dueAtEpochDay: Long? = null,
    val remindBeforeMinutes: Int? = null,
    val createdAtEpochDay: Long,
)

/** Thin wrapper over [TodoItemDao]; reminder timing lives in the reminder engine. */
class TodoItemRepository(
    private val dao: TodoItemDao,
) {
    suspend fun save(params: TodoItemParams): Long = dao.upsert(params.toEntity())

    /** Active (not yet completed) to-dos of one car, oldest first. */
    fun observeActiveForVehicle(vehicleId: Long): Flow<List<TodoItemEntity>> = dao.observeActiveForVehicle(vehicleId)

    /** Archived (completed) to-dos of one car — newest completion first. */
    fun observeArchivedForVehicle(vehicleId: Long): Flow<List<TodoItemEntity>> =
        dao.observeArchivedForVehicle(vehicleId)

    /** Non-null archives the item, null un-archives it back to the active list. */
    suspend fun setCompletedAt(
        id: Long,
        completedAtEpochDay: Long?,
    ) = dao.setCompletedAt(id, completedAtEpochDay)

    suspend fun deleteById(id: Long) = dao.deleteById(id)
}

private fun TodoItemParams.toEntity() =
    TodoItemEntity(
        id = id,
        vehicleId = vehicleId,
        title = title,
        note = note,
        dueAtEpochDay = dueAtEpochDay,
        remindBeforeMinutes = remindBeforeMinutes,
        completedAtEpochDay = null,
        createdAtEpochDay = createdAtEpochDay,
    )
