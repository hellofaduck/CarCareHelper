package com.carcarehelper.app.data.repository

import com.carcarehelper.app.data.db.dao.TireSetDao
import com.carcarehelper.app.data.db.dao.TireSetEventDao
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetEventEntity
import com.carcarehelper.app.data.db.entity.TireSetStatus
import kotlinx.coroutines.flow.Flow

/** One install/remove point of a set, as passed to [TireSetRepository.save] via [TireSetParams.history]. */
data class TireSetEventParams(
    val epochDay: Long,
    val installed: Boolean,
    val km: Int? = null,
)

/** Params for creating or updating a tire set; [id] == 0 inserts a new row. */
data class TireSetParams(
    val id: Long = 0L,
    val vehicleId: Long,
    val brand: String,
    val model: String? = null,
    val size: String? = null,
    val season: TireSeason,
    val status: TireSetStatus,
    val installedEpochDay: Long? = null,
    val installedKm: Int? = null,
    val removedEpochDay: Long? = null,
    val removedKm: Int? = null,
    val notes: String? = null,
    /**
     * The set's whole install/remove history, oldest first. A non-null list
     * REPLACES whatever history the set had (the import passes every cycle of
     * the source); null — the default — leaves the recorded history alone.
     */
    val history: List<TireSetEventParams>? = null,
)

/**
 * Thin wrapper over [TireSetDao] and [TireSetEventDao]; business rules live
 * in the domain layer (core/tires).
 *
 * The row holds the latest installed span; the history holds every point of
 * the set's life. [recordInstall] and [recordRemoval] keep the two in step —
 * lifetime mileage is summed from the history, the current span is read from
 * the row.
 *
 * NOTE: deliberately no deleteById here. Tire sets leave the screen via the
 * retire lifecycle (INSTALLED → AWAITING → RETIRED, see core/tires), which
 * preserves the mileage history of every installed span; a hard delete would
 * silently drop that history. If a real delete is ever needed, it must first
 * decide what happens to the recorded swap/removal points of other sets.
 */
class TireSetRepository(
    private val dao: TireSetDao,
    private val eventDao: TireSetEventDao,
) {
    /** Persists the set; a params object carrying a [TireSetParams.history] rewrites it. */
    suspend fun save(params: TireSetParams): Long {
        // The row id is known whenever a row is updated; only an insert needs
        // the generated one.
        val generatedId = dao.upsert(params.toEntity())
        val id = params.id.takeIf { it != 0L } ?: generatedId
        params.history?.let { history ->
            eventDao.deleteForTireSet(id)
            eventDao.insertAll(history.map { point -> point.toEntity(id) })
        }
        return id
    }

    fun observeForVehicle(vehicleId: Long): Flow<List<TireSetEntity>> = dao.observeForVehicle(vehicleId)

    /** Every install/remove point of the car's sets, chronological. */
    fun observeEventsForVehicle(vehicleId: Long): Flow<List<TireSetEventEntity>> = eventDao.observeForVehicle(vehicleId)

    /** All rows across vehicles (full-backup enumeration). */
    suspend fun getAll(): List<TireSetEntity> = dao.getAll()

    suspend fun getAllEvents(): List<TireSetEventEntity> = eventDao.getAll()

    suspend fun setStatus(
        id: Long,
        status: TireSetStatus,
    ) = dao.setStatus(id, status)

    /**
     * Takes the set off the car (swap or retire): the removal point lands both
     * on the row — the latest span — and in its history. A set mounted before
     * its history existed (or saved without one) keeps that install on the
     * row only, so it is written into the history first: otherwise the span
     * would close without ever opening and its mileage would be lost.
     */
    suspend fun recordRemoval(
        id: Long,
        status: TireSetStatus,
        removedEpochDay: Long,
        removedKm: Int?,
    ) {
        val set = dao.getById(id) ?: return
        dao.setStatusAndRemoval(id, status, removedEpochDay, removedKm)
        val mountedOnRowOnly = set.installedEpochDay != null && set.removedEpochDay == null
        if (mountedOnRowOnly && eventDao.getForTireSet(id).lastOrNull()?.installed != true) {
            eventDao.insert(
                TireSetEventEntity(
                    tireSetId = id,
                    epochDay = checkNotNull(set.installedEpochDay),
                    installed = true,
                    km = set.installedKm,
                ),
            )
        }
        eventDao.insert(
            TireSetEventEntity(tireSetId = id, epochDay = removedEpochDay, installed = false, km = removedKm),
        )
    }

    /**
     * Mounts the set: the install point opens a new span in its history and
     * becomes the latest one on the row (a stale removal point from the
     * previous span goes with it). The status is the caller's to set.
     */
    suspend fun recordInstall(
        id: Long,
        epochDay: Long,
        odometerKm: Int?,
    ) {
        dao.setInstallPoint(id, epochDay, odometerKm)
        eventDao.insert(TireSetEventEntity(tireSetId = id, epochDay = epochDay, installed = true, km = odometerKm))
    }

    suspend fun getInstalledForVehicle(vehicleId: Long): List<TireSetEntity> = dao.getInstalledForVehicle(vehicleId)

    suspend fun getById(id: Long): TireSetEntity? = dao.getById(id)
}

private fun TireSetParams.toEntity() =
    TireSetEntity(
        id = id,
        vehicleId = vehicleId,
        brand = brand,
        model = model,
        size = size,
        season = season,
        status = status,
        installedEpochDay = installedEpochDay,
        installedKm = installedKm,
        removedEpochDay = removedEpochDay,
        removedKm = removedKm,
        notes = notes,
    )

private fun TireSetEventParams.toEntity(tireSetId: Long) =
    TireSetEventEntity(
        tireSetId = tireSetId,
        epochDay = epochDay,
        installed = installed,
        km = km,
    )
