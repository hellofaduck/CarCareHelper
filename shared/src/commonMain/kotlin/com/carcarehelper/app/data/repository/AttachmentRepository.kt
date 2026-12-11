package com.carcarehelper.app.data.repository

import com.carcarehelper.app.data.db.dao.AttachmentDao
import com.carcarehelper.app.data.db.entity.AttachmentEntity
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import kotlinx.coroutines.flow.Flow

/** Params for registering an attachment; the file itself is managed by the caller. */
data class AttachmentParams(
    val ownerType: AttachmentOwnerType,
    val ownerId: Long,
    /** Relative path within the app files dir. */
    val fileName: String,
    val mimeType: String,
    val createdAtEpochDay: Long,
)

/** Thin wrapper over [AttachmentDao]; file storage lives outside the DB layer. */
class AttachmentRepository(
    private val dao: AttachmentDao,
) {
    suspend fun add(params: AttachmentParams): Long = dao.insert(params.toEntity())

    fun observeFor(
        ownerType: AttachmentOwnerType,
        ownerId: Long,
    ): Flow<List<AttachmentEntity>> = dao.observeFor(ownerType, ownerId)

    /** All registered attachment rows (full-backup enumeration). */
    suspend fun getAll(): List<AttachmentEntity> = dao.getAll()

    /** The same rows as [observeFor], as a plain read. */
    suspend fun getFor(
        ownerType: AttachmentOwnerType,
        ownerId: Long,
    ): List<AttachmentEntity> = dao.getFor(ownerType, ownerId)

    suspend fun deleteById(id: Long) = dao.deleteById(id)

    /** Drops every row of one owner; used when the owner row itself is deleted. */
    suspend fun deleteForOwner(
        ownerType: AttachmentOwnerType,
        ownerId: Long,
    ) = dao.deleteForOwner(ownerType, ownerId)
}

private fun AttachmentParams.toEntity() =
    AttachmentEntity(
        ownerType = ownerType,
        ownerId = ownerId,
        fileName = fileName,
        mimeType = mimeType,
        createdAtEpochDay = createdAtEpochDay,
    )
