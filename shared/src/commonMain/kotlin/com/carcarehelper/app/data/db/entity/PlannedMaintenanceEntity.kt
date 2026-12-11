package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Lifecycle of a planned maintenance item. Stored as TEXT with the constant name. */
enum class PlannedMaintenanceStatus {
    PLANNED,
    DONE,
    CANCELLED,
}

/** An upcoming maintenance item for a vehicle, optionally linked to a service preset. */
@Entity(
    tableName = "planned_maintenance",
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
data class PlannedMaintenanceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val vehicleId: Long,
    /** Optional link to the service preset this item came from. */
    val presetId: Long? = null,
    val title: String,
    val dueEpochDay: Long? = null,
    val dueKm: Int? = null,
    val status: PlannedMaintenanceStatus,
    val notes: String? = null,
)
