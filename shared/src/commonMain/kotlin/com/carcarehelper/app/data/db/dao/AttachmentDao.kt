package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.carcarehelper.app.data.db.entity.AttachmentEntity
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import kotlinx.coroutines.flow.Flow

@Dao
interface AttachmentDao {
    @Insert
    suspend fun insert(attachment: AttachmentEntity): Long

    @Query("SELECT * FROM attachments WHERE ownerType = :ownerType AND ownerId = :ownerId ORDER BY id")
    fun observeFor(
        ownerType: AttachmentOwnerType,
        ownerId: Long,
    ): Flow<List<AttachmentEntity>>

    /** All registered attachment rows (full-backup enumeration). */
    @Query("SELECT * FROM attachments ORDER BY id")
    suspend fun getAll(): List<AttachmentEntity>

    /** The same rows as [observeFor], as a plain read. */
    @Query("SELECT * FROM attachments WHERE ownerType = :ownerType AND ownerId = :ownerId ORDER BY id")
    suspend fun getFor(
        ownerType: AttachmentOwnerType,
        ownerId: Long,
    ): List<AttachmentEntity>

    @Query("DELETE FROM attachments WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** Drops every row of one owner; used when the owner row itself is deleted. */
    @Query("DELETE FROM attachments WHERE ownerType = :ownerType AND ownerId = :ownerId")
    suspend fun deleteForOwner(
        ownerType: AttachmentOwnerType,
        ownerId: Long,
    )
}
