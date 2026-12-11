package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.OperationItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
// Twelve query shapes is the honest surface of the works table; bundling them
// into fewer @Transaction methods would blur the repository seams.
@Suppress("TooManyFunctions")
interface OperationDao {
    @Upsert
    suspend fun upsert(operation: OperationEntity): Long

    @Query("SELECT * FROM operations WHERE vehicleId = :vehicleId ORDER BY epochDay DESC, id DESC")
    fun observeAllForVehicle(vehicleId: Long): Flow<List<OperationEntity>>

    /** Live feed of every operation across all vehicles (the services tab's per-service history). */
    @Query("SELECT * FROM operations ORDER BY epochDay DESC, id DESC")
    fun observeAll(): Flow<List<OperationEntity>>

    /** All rows across vehicles (full-backup enumeration). */
    @Query("SELECT * FROM operations ORDER BY id")
    suspend fun getAll(): List<OperationEntity>

    @Query("SELECT * FROM operations WHERE id = :id")
    suspend fun getById(id: Long): OperationEntity?

    @Query("DELETE FROM operations WHERE id = :id")
    suspend fun deleteById(id: Long)

    // operation_items: child rows of one operation, hosted here because the
    // table is owned by the operation aggregate and its repository.

    @Insert
    suspend fun insertItems(items: List<OperationItemEntity>): List<Long>

    @Query("SELECT * FROM operation_items WHERE operationId = :operationId ORDER BY sortOrder, id")
    suspend fun getItemsForOperation(operationId: Long): List<OperationItemEntity>

    /** All item rows across operations (full-backup enumeration), stable order. */
    @Query("SELECT * FROM operation_items ORDER BY operationId, sortOrder, id")
    suspend fun getAllItems(): List<OperationItemEntity>

    @Query("DELETE FROM operation_items WHERE operationId = :operationId")
    suspend fun deleteItemsForOperation(operationId: Long)

    /**
     * Delete-then-insert item replacement as ONE transaction: a reader (or a
     * crash) can never observe the operation with its rows already gone and
     * the new ones not yet in.
     */
    @Transaction
    suspend fun replaceItemsForOperation(
        operationId: Long,
        items: List<OperationItemEntity>,
    ) {
        deleteItemsForOperation(operationId)
        insertItems(items)
    }
}
