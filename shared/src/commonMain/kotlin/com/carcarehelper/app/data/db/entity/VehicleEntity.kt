package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A vehicle in the garage. Dates are epoch days ([kotlinx.datetime.LocalDate.toEpochDays]). */
@Entity(tableName = "vehicles")
data class VehicleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    /** User-given name; optional — empty when the car is known by its make and model. */
    val name: String,
    val make: String,
    val model: String,
    val year: Int? = null,
    val vin: String? = null,
    val stsNumber: String? = null,
    val createdAtEpochDay: Long,
) {
    /**
     * What the app calls this car: the [name] when there is one, otherwise
     * "make model" (whitespace-only parts are skipped); empty when nothing is
     * set. Computed on every read — it has no backing field, so Room neither
     * stores it nor sees a schema change.
     */
    val displayName: String
        get() =
            name.trim().ifBlank {
                listOf(make, model).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
            }

    /**
     * The quiet "make · model" line shown under a CUSTOM name; null without
     * one, because the display name already is "make model" there.
     */
    fun makeModelLine(): String? {
        if (name.isBlank()) return null
        return listOf(make, model)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(SECONDARY_SEPARATOR)
            .ifBlank { null }
    }
}

private const val SECONDARY_SEPARATOR = " · "
