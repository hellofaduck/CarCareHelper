package com.carcarehelper.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.OperationItemEntity

/**
 * The «ТО» write aggregate ([OperationEntity.isMaintenance]): saving such an
 * event is THREE writes over two tables — the operation row, its works/parts
 * rows and the wear reset of the vehicle's routine parts — so they get ONE
 * DAO (and one transactional entry point) instead of being sequenced across
 * [OperationDao] and [PartDao], where no cross-DAO transaction is possible.
 * The queries mirror the owning DAOs' shapes; Room happily binds the same
 * tables in several DAOs.
 */
@Dao
interface MaintenanceDao {
    @Upsert
    suspend fun upsertOperation(operation: OperationEntity): Long

    @Query("DELETE FROM operation_items WHERE operationId = :operationId")
    suspend fun deleteOperationItems(operationId: Long)

    @Insert
    suspend fun insertOperationItems(items: List<OperationItemEntity>)

    /**
     * The wear reset: every routine (isRoutineService) part still ACTIVE on
     * the vehicle restarts its service life from the event's date and
     * odometer, exactly like a manual «Сбросить износ» — forecasts recompute
     * from this ТО. Replaced/removed parts keep their history untouched; a
     * null event odometer resets the km baseline to null (the distance
     * dimension goes untracked until the next reading).
     */
    @Query(
        "UPDATE parts SET installedEpochDay = :epochDay, installedKm = :km " +
            "WHERE vehicleId = :vehicleId AND status = 'ACTIVE' AND isRoutineService = 1",
    )
    suspend fun resetRoutineParts(
        vehicleId: Long,
        epochDay: Long,
        km: Int?,
    )

    /**
     * The single write behind saving a «ТО» operation: the row, its item rows
     * and the routine-parts reset land in ONE transaction — a crash or a
     * concurrent reader can never observe the «ТО» event with the routine
     * baselines not yet restarted from it. The items' operationId is filled in
     * with the saved row's id.
     */
    @Transaction
    suspend fun saveMaintenanceAndResetRoutineParts(
        operation: OperationEntity,
        items: List<OperationItemEntity>,
    ): Long {
        val rowId = upsertOperation(operation)
        // @Upsert reports -1 when an EXISTING row was updated (the update path
        // has no insert row id) — the explicit id on the entity is the truth
        // then, same normalization as OperationRepository.save.
        val id = if (rowId == UPSERT_UPDATED) operation.id else rowId
        deleteOperationItems(id)
        insertOperationItems(items.map { item -> item.copy(operationId = id) })
        resetRoutineParts(operation.vehicleId, operation.epochDay, operation.odometerKm)
        return id
    }
}

/** SQLite row ids are never negative; Room's `@Upsert` returns this on update. */
private const val UPSERT_UPDATED = -1L
