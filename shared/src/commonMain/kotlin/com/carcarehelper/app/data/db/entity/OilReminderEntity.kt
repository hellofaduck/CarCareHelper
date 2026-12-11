package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/**
 * Per-vehicle config of the optional «проверить уровень масла» reminder: how
 * often (in days) the user wants to be nudged and — optionally — at what
 * mileage increment. NO row for a car means the reminder is off; deleting the
 * row turns it off again (taking the km interval with it).
 *
 * [intervalKm] is nullable: null (the pre-v8 state) means mileage is not
 * tracked for this car. A positive value counts the interval from the last
 * recorded check's odometer — when that check carries one.
 */
@Entity(
    tableName = "oil_reminder",
    foreignKeys = [
        ForeignKey(
            entity = VehicleEntity::class,
            parentColumns = ["id"],
            childColumns = ["vehicleId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class OilReminderEntity(
    @PrimaryKey val vehicleId: Long,
    val intervalDays: Int,
    val intervalKm: Int? = null,
)
