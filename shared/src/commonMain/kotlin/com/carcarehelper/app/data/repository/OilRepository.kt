package com.carcarehelper.app.data.repository

import com.carcarehelper.app.data.db.dao.OilCheckDao
import com.carcarehelper.app.data.db.dao.OilReminderDao
import com.carcarehelper.app.data.db.entity.OilCheckEntity
import com.carcarehelper.app.data.db.entity.OilReminderEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** Params for recording one oil level check; [levelPercent] must be 0..100. */
data class OilCheckParams(
    val vehicleId: Long,
    val epochDay: Long,
    val odometerKm: Int? = null,
    val levelPercent: Int,
)

/**
 * The oil picture of one car as a single stream: its checks (newest first)
 * and its reminder intervals (null = reminder off; [reminderIntervalKm] is
 * null also when the reminder runs on days only). Pairing them here keeps
 * the profile screen's state assembly at one flow per concern.
 */
data class OilOverview(
    val checks: List<OilCheckEntity>,
    val reminderIntervalDays: Int?,
    val reminderIntervalKm: Int? = null,
)

/**
 * Thin wrapper over [OilCheckDao] and [OilReminderDao]; consumption deltas and
 * reminder thresholds live in the domain layer (core/reminders, ui/profile).
 */
class OilRepository(
    private val checkDao: OilCheckDao,
    private val reminderDao: OilReminderDao,
) {
    /** Appends a check; the level is clamped by contract, not by the database. */
    suspend fun recordCheck(params: OilCheckParams): Long {
        require(params.levelPercent in 0..100) { "levelPercent must be 0..100, was ${params.levelPercent}" }
        return checkDao.insert(params.toEntity())
    }

    /** Drops a mistyped check — deleting the LAST one also rewinds the reminder countdown. */
    suspend fun deleteCheck(id: Long) = checkDao.deleteById(id)

    /** Checks-only stream — the timeline's combined rows. */
    fun observeChecksForVehicle(vehicleId: Long): Flow<List<OilCheckEntity>> = checkDao.observeForVehicle(vehicleId)

    fun observeOverviewForVehicle(vehicleId: Long): Flow<OilOverview> =
        combine(
            checkDao.observeForVehicle(vehicleId),
            reminderDao.observeForVehicle(vehicleId),
        ) { checks, reminder -> OilOverview(checks, reminder?.intervalDays, reminder?.intervalKm) }

    /** The check the reminder interval counts from; null until the first one is recorded. */
    suspend fun latestCheckForVehicle(vehicleId: Long): OilCheckEntity? = checkDao.latestForVehicle(vehicleId)

    /** The car's reminder interval, or null when the reminder is off. */
    suspend fun reminderForVehicle(vehicleId: Long): OilReminderEntity? = reminderDao.getForVehicle(vehicleId)

    /**
     * Persists the interval, or turns the reminder off when [intervalDays] is
     * null (deleting the row takes the km interval with it). Changing the days
     * keeps the configured km interval untouched.
     */
    suspend fun setReminderInterval(
        vehicleId: Long,
        intervalDays: Int?,
    ) {
        if (intervalDays == null) {
            reminderDao.deleteForVehicle(vehicleId)
        } else {
            require(intervalDays > 0) { "intervalDays must be positive, was $intervalDays" }
            val existingKm = reminderDao.getForVehicle(vehicleId)?.intervalKm
            reminderDao.upsert(
                OilReminderEntity(vehicleId = vehicleId, intervalDays = intervalDays, intervalKm = existingKm),
            )
        }
    }

    /**
     * Persists the optional mileage interval; null clears it ("not tracked by
     * km"). A car without a reminder row has nothing to configure — the km
     * interval is an addition to an active days cadence, not a standalone one.
     */
    suspend fun setReminderIntervalKm(
        vehicleId: Long,
        intervalKm: Int?,
    ) {
        val existing = reminderDao.getForVehicle(vehicleId) ?: return
        if (intervalKm != null) {
            require(intervalKm > 0) { "intervalKm must be positive, was $intervalKm" }
        }
        reminderDao.upsert(existing.copy(intervalKm = intervalKm))
    }

    /** All check rows across vehicles (full-backup enumeration). */
    suspend fun getAllChecks(): List<OilCheckEntity> = checkDao.getAllForBackup()

    /** All reminder config rows across vehicles (full-backup enumeration). */
    suspend fun getAllReminders(): List<OilReminderEntity> = reminderDao.getAllForBackup()
}

private fun OilCheckParams.toEntity() =
    OilCheckEntity(
        vehicleId = vehicleId,
        epochDay = epochDay,
        odometerKm = odometerKm,
        levelPercent = levelPercent,
    )
