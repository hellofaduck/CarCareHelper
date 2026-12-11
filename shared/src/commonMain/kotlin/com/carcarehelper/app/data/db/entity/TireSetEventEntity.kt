package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One point of a tire set's life: mounted on or taken off the car. A set that
 * is swapped every season collects several such points, and its mileage is
 * the sum of every install→remove cycle plus the open one — the `tire_sets`
 * row alone can only describe its latest span.
 */
@Entity(
    tableName = "tire_set_events",
    foreignKeys = [
        ForeignKey(
            entity = TireSetEntity::class,
            parentColumns = ["id"],
            childColumns = ["tireSetId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("tireSetId")],
)
data class TireSetEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val tireSetId: Long,
    val epochDay: Long,
    /** True when the set went on the car that day, false when it came off. */
    val installed: Boolean,
    /** Odometer at that point; null when the source had none. */
    val km: Int?,
)
