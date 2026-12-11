package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Timeline category of an operation. Stored as TEXT with the constant name. */
enum class OperationCategory {
    MAINTENANCE,
    REPAIR,
    TUNING,
    TIRE_SERVICE,
    PART,
    OTHER,
}

/** A service/repair record in the vehicle timeline. */
@Entity(
    tableName = "operations",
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
data class OperationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val vehicleId: Long,
    /** Date of the operation as epoch day. */
    val epochDay: Long,
    val odometerKm: Int? = null,
    val category: OperationCategory,
    val title: String,
    /** Free-form multiline description. */
    val details: String? = null,
    val partsCost: Long? = null,
    val laborCost: Long? = null,
    val totalCost: Long? = null,
    val place: String? = null,
    val comment: String? = null,
    /**
     * «ТО»: the record is a scheduled maintenance event, shown with the «ТО»
     * badge on the timeline. Saving such an event restarts the wear baseline
     * (install point) of every routine part of the vehicle — the parts marked
     * [PartEntity.isRoutineService], ACTIVE only.
     */
    val isMaintenance: Boolean = false,
)
