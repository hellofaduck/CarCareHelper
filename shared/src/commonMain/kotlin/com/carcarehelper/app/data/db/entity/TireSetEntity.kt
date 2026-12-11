package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Season a tire set is meant for. Stored as TEXT with the constant name. */
enum class TireSeason {
    SUMMER,
    WINTER,
    ALL_SEASON,
}

/** Lifecycle of a tire set. Stored as TEXT with the constant name. */
enum class TireSetStatus {
    INSTALLED,
    AWAITING,
    RETIRED,
}

/** A physical set of tires that can be installed, stored or retired. */
@Entity(
    tableName = "tire_sets",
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
data class TireSetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val vehicleId: Long,
    val brand: String,
    val model: String? = null,
    val size: String? = null,
    val season: TireSeason,
    val status: TireSetStatus,
    /** Null while the set is AWAITING (not yet mounted). */
    val installedEpochDay: Long? = null,
    val installedKm: Int? = null,
    /**
     * When the set last came off the car (swap or retire): the day and
     * odometer at that moment. Null while INSTALLED, for sets never mounted,
     * and for legacy rows written before the removal columns existed (v1).
     */
    val removedEpochDay: Long? = null,
    val removedKm: Int? = null,
    val notes: String? = null,
)
