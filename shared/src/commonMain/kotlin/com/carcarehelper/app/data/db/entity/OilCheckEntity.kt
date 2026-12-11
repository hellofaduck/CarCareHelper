package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One recorded «проверить уровень масла» point: the measured level (percent of
 * the dipstick span), optionally with the odometer at that moment. The chain
 * of a car's checks — newest to oldest — is what oil consumption between
 * changes is read from; an oil change simply starts a fresh chain.
 */
@Entity(
    tableName = "oil_checks",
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
data class OilCheckEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val vehicleId: Long,
    val epochDay: Long,
    /** Odometer at the check; null when the source had none. */
    val odometerKm: Int?,
    /** Measured oil level, 0..100. */
    val levelPercent: Int,
)
