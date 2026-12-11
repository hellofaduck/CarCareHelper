package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Kind of insurance policy. Stored as TEXT with the constant name. */
enum class InsuranceType {
    OSAGO,
    KASKO,
    CUSTOM,
}

/** An insurance policy attached to a vehicle. */
@Entity(
    tableName = "insurances",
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
data class InsuranceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val vehicleId: Long,
    val type: InsuranceType,
    /** Free-form label shown when [type] is [InsuranceType.CUSTOM]. */
    val customTypeLabel: String? = null,
    val insurer: String? = null,
    val policyNumber: String? = null,
    val startEpochDay: Long? = null,
    val endEpochDay: Long,
    val cost: Long? = null,
    val notes: String? = null,
)
