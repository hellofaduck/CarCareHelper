package com.carcarehelper.app.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Polymorphic owner type of an attachment. Stored as TEXT with the constant
 * name; there is no foreign key because the owner table varies.
 */
enum class AttachmentOwnerType {
    VEHICLE,
    INSURANCE,
    OPERATION,

    /** СТС registration certificate, front side (vehicle data). */
    STS_FRONT,

    /** СТС registration certificate, back side (owner data). */
    STS_BACK,
}

/** A file attached to a vehicle, insurance policy or operation. */
@Entity(
    tableName = "attachments",
    indices = [Index("ownerType", "ownerId")],
)
data class AttachmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val ownerType: AttachmentOwnerType,
    val ownerId: Long,
    /** Relative path within the app files dir. */
    val fileName: String,
    val mimeType: String,
    val createdAtEpochDay: Long,
)
