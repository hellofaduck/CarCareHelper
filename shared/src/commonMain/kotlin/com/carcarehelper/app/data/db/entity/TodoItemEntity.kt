package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** A personal to-do item on the Plan tab (issue #39). */
@Entity(
    tableName = "todo_items",
    foreignKeys = [
        ForeignKey(
            entity = VehicleEntity::class,
            parentColumns = ["id"],
            childColumns = ["vehicleId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("vehicleId")],
)
data class TodoItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val vehicleId: Long,
    val title: String,
    /** Free-form note body; never shown in the general list, only inside the item view. */
    val note: String? = null,
    /** Optional due date. */
    val dueAtEpochDay: Long? = null,
    /**
     * Advance-reminder lead; null = no reminder. The reminder fires when now
     * reaches (due day's local midnight) − lead.
     */
    val remindBeforeMinutes: Int? = null,
    /** null = active; non-null = completed/archived on that day. */
    val completedAtEpochDay: Long? = null,
    val createdAtEpochDay: Long,
)
