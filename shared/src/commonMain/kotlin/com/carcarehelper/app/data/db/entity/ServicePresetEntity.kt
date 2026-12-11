package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A user-defined preset of a service place (workshop, tire shop, ...).
 *
 * [mapsUrl] MUST stay the last property: the v6 → v7 migration adds the
 * column with ALTER TABLE, which appends it at the end of the table, and
 * Room's post-migration validation compares column order too.
 */
@Entity(tableName = "service_presets")
data class ServicePresetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val contact: String? = null,
    val address: String? = null,
    val typicalWork: String? = null,
    /** Optional direct link (Yandex.Maps and alike) shown as the open-in-maps action. */
    val mapsUrl: String? = null,
)
