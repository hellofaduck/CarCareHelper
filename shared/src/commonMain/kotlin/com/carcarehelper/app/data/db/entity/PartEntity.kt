package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Lifecycle of an installed consumable. Stored as TEXT with the constant name. */
enum class PartStatus {
    ACTIVE,
    REPLACED,
    REMOVED,
}

/** An installed consumable part tracked for wear (oil, filters, brake pads, ...). */
@Entity(
    tableName = "parts",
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
data class PartEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val vehicleId: Long,
    val name: String,
    /** Grouping tag, e.g. "engine", "filter", "brakes". */
    val tag: String? = null,
    val installedEpochDay: Long,
    val installedKm: Int? = null,
    val intervalKm: Int? = null,
    val intervalMonths: Int? = null,
    val status: PartStatus,
    /**
     * When the part came off the car (replaced or removed): the day and the
     * odometer at that moment. Null while the part is ACTIVE and for history
     * rows written before these columns existed (v3).
     */
    val removedEpochDay: Long? = null,
    val removedKm: Int? = null,
    /** Optional link to the operation that installed this part. */
    val operationId: Long? = null,
    val notes: String? = null,
    /**
     * «Часть ТО»: the part belongs to the vehicle's standard maintenance
     * routine, so a «ТО» timeline event restarts its wear baseline (the
     * install point) — see [OperationEntity.isMaintenance].
     */
    val isRoutineService: Boolean = false,
)
