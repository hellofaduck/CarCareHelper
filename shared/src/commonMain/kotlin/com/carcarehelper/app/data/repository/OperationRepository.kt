package com.carcarehelper.app.data.repository

import com.carcarehelper.app.data.db.dao.OperationDao
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.OperationItemEntity
import com.carcarehelper.app.data.db.entity.OperationItemKind
import kotlinx.coroutines.flow.Flow

/** Params for one row of an operation's works/parts table; [id] == 0 inserts a new row. */
data class OperationItemParams(
    val id: Long = 0L,
    val operationId: Long = 0L,
    val kind: OperationItemKind,
    val name: String,
    val cost: Long? = null,
    val sortOrder: Int = 0,
)

/** Params for creating or updating a timeline operation; [id] == 0 inserts a new row. */
data class OperationParams(
    val id: Long = 0L,
    val vehicleId: Long,
    val epochDay: Long,
    val odometerKm: Int? = null,
    val category: OperationCategory,
    val title: String,
    val details: String? = null,
    val partsCost: Long? = null,
    val laborCost: Long? = null,
    val totalCost: Long? = null,
    val place: String? = null,
    val comment: String? = null,
    /**
     * «ТО»: the record is a scheduled maintenance event. Saving it also
     * restarts the wear baseline of the vehicle's routine (isRoutineService)
     * ACTIVE parts — see [saveMaintenance].
     */
    val isMaintenance: Boolean = false,
    /** Works/parts table rows; an empty list means the operation has no table. */
    val items: List<OperationItemParams> = emptyList(),
)

/** Thin wrapper over [OperationDao]; business rules live in the domain layer. */
class OperationRepository(
    private val dao: OperationDao,
) {
    /**
     * Upserts an operation and returns its row id. Room's `@Upsert` reports -1
     * when an EXISTING row was updated (the update path has no insert row id),
     * so the caller's explicit [OperationParams.id] is the truth in that case —
     * callers chain item writes off the returned id and must not see -1.
     */
    suspend fun save(params: OperationParams): Long {
        val rowId = dao.upsert(params.toEntity())
        return if (rowId != UPSERT_UPDATED) rowId else params.id
    }

    /**
     * Replaces the item rows of [operationId] with [items] via
     * delete-then-insert inside ONE transaction (see
     * [OperationDao.replaceItemsForOperation]): a concurrent reader or a crash
     * between the two statements can never observe the operation with its
     * rows gone and the new ones not yet in. The rows' operationId is forced
     * to [operationId] — callers may leave it unset ([OperationItemParams]
     * defaults it to 0).
     */
    suspend fun saveItems(
        operationId: Long,
        items: List<OperationItemParams>,
    ) {
        dao.replaceItemsForOperation(
            operationId,
            items.map { item -> item.toEntity(operationId) },
        )
    }

    /** Item rows of one operation, table order; used to reopen the form in table mode. */
    suspend fun getItemsForOperation(operationId: Long): List<OperationItemEntity> =
        dao.getItemsForOperation(operationId)

    /** All item rows across operations (full-backup enumeration). */
    suspend fun getAllItems(): List<OperationItemEntity> = dao.getAllItems()

    fun observeAllForVehicle(vehicleId: Long): Flow<List<OperationEntity>> = dao.observeAllForVehicle(vehicleId)

    /** Live feed of every operation across all vehicles (the services tab's per-service history). */
    fun observeAll(): Flow<List<OperationEntity>> = dao.observeAll()

    /** All rows across vehicles (full-backup enumeration). */
    suspend fun getAll(): List<OperationEntity> = dao.getAll()

    suspend fun getById(id: Long): OperationEntity? = dao.getById(id)

    suspend fun deleteById(id: Long) = dao.deleteById(id)

    private companion object {
        /** SQLite row ids are never negative; `@Upsert` returns this on update. */
        const val UPSERT_UPDATED = -1L
    }
}

private fun OperationParams.toEntity() =
    OperationEntity(
        id = id,
        vehicleId = vehicleId,
        epochDay = epochDay,
        odometerKm = odometerKm,
        category = category,
        title = title,
        details = details,
        partsCost = partsCost,
        laborCost = laborCost,
        totalCost = totalCost,
        place = place,
        comment = comment,
        isMaintenance = isMaintenance,
    )

/** The explicit [operationId] wins over the param's placeholder (0 for new rows). */
private fun OperationItemParams.toEntity(operationId: Long) =
    OperationItemEntity(
        operationId = operationId,
        kind = kind,
        name = name,
        cost = cost,
        sortOrder = sortOrder,
    )
