package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The ids the two stock policy kinds persist under. They are STABLE ASCII
 * tokens, never shown as-is: the display layer maps them to localized labels
 * (`insurance_type_osago` / `insurance_type_kasko`) on both platforms. Any
 * other value is a user-named policy and renders verbatim — the user types
 * the exact name they want to see.
 */
object InsuranceTypeNames {
    const val OSAGO = "OSAGO"
    const val KASKO = "KASKO"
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
    /**
     * The policy kind as persisted: a stock [InsuranceTypeNames] id or the
     * user's own name for any other kind (never blank in practice — a blank
     * value renders as the generic «Other» label).
     */
    val typeName: String,
    val insurer: String? = null,
    val policyNumber: String? = null,
    val startEpochDay: Long? = null,
    val endEpochDay: Long,
    val cost: Long? = null,
    val notes: String? = null,
)
