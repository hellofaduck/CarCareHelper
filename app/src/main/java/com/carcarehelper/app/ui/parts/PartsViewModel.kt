package com.carcarehelper.app.ui.parts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carcarehelper.app.core.odometer.OdometerPoint
import com.carcarehelper.app.core.odometer.OdometerStats
import com.carcarehelper.app.core.tires.TireHistoryPoint
import com.carcarehelper.app.core.tires.TireMileage
import com.carcarehelper.app.core.tires.TireStatus
import com.carcarehelper.app.core.toJava
import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.core.wear.Wear
import com.carcarehelper.app.core.wear.WearThreshold
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetEventEntity
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.TireSetParams
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.notifications.CalendarEventCleanup
import com.carcarehelper.app.settings.VehicleSelectionStore
import com.carcarehelper.app.settings.resolveSelection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Wear summary of one part; every field except [tracked] is null when untracked. */
data class PartWear(
    val tracked: Boolean,
    val fraction: Float?,
    val threshold: WearThreshold?,
    val remainingKm: Int?,
    val remainingDays: Long?,
    val forecastEpochDay: Long?,
)

/** One part prepared for display: the stored row plus its live wear. */
data class PartUiModel(
    val entity: PartEntity,
    val wear: PartWear,
)

/**
 * One tire set prepared for display; [mileageKm] sums every season it ran, null
 * when never installed. For a RETIRED set, [retireEpochDay]/[retireKm] are the
 * day and odometer of its last recorded removal (the latest installed=false
 * point of its history); null when the history has none — never duplicated on
 * the row.
 */
data class TireSetUiModel(
    val entity: TireSetEntity,
    val mileageKm: Int?,
    val retireEpochDay: Long? = null,
    val retireKm: Int? = null,
)

/** UI state of the Parts tab; a null [vehicle] means the first-run empty state. */
data class PartsUiState(
    val initialLoading: Boolean = true,
    val vehicle: VehicleEntity? = null,
    val currentOdometerKm: Int? = null,
    val odometerPoints: List<OdometerPoint> = emptyList(),
    /** Parts on the car right now, most worn first. */
    val parts: List<PartUiModel> = emptyList(),
    /** Parts that came off — replaced or removed — kept with their install/removal history. */
    val archivedParts: List<PartUiModel> = emptyList(),
    /** Sets on the car or in storage: everything but the retired ones. */
    val tireSets: List<TireSetUiModel> = emptyList(),
    /** Written-off sets for the collapsed «Списанная резина» block, latest retire first. */
    val retiredTires: List<TireSetUiModel> = emptyList(),
) {
    /** The part with this id wherever it lives; null for 0, the "no target" id. */
    fun part(id: Long): PartEntity? = (parts + archivedParts).firstOrNull { id != 0L && it.entity.id == id }?.entity

    /** The tire set with this id, active or retired; null for 0, the "no target" id. */
    fun tireSet(id: Long): TireSetEntity? =
        (tireSets + retiredTires).firstOrNull { id != 0L && it.entity.id == id }?.entity
}

/** Collaborators of [PartsViewModel] bundled to keep constructors small. */
data class PartsDependencies(
    val vehicleRepository: VehicleRepository,
    val selectionStore: VehicleSelectionStore,
    val partRepository: PartRepository,
    val tireSetRepository: TireSetRepository,
    val odometerRepository: OdometerRepository,
    val operationRepository: OperationRepository,
    /** Deletes the calendar events tracked for permanently deleted parts. */
    val calendarEventCleanup: CalendarEventCleanup = CalendarEventCleanup { },
)

@OptIn(ExperimentalCoroutinesApi::class)
class PartsViewModel(
    dependencies: PartsDependencies,
) : ViewModel() {
    private val vehicleRepository = dependencies.vehicleRepository

    private val partRepository = dependencies.partRepository

    private val tireSetRepository = dependencies.tireSetRepository

    private val odometerRepository = dependencies.odometerRepository

    private val operationRepository = dependencies.operationRepository

    private val calendarEventCleanup = dependencies.calendarEventCleanup

    val uiState: StateFlow<PartsUiState> =
        combine(
            vehicleRepository.observeAll(),
            dependencies.selectionStore.selection,
        ) { vehicles, selectedId -> resolveSelection(selectedId, vehicles) }
            .flatMapLatest { vehicle ->
                if (vehicle == null) {
                    flowOf(PartsUiState(initialLoading = false))
                } else {
                    combine(
                        partRepository.observeAllForVehicle(vehicle.id),
                        tireSetRepository.observeForVehicle(vehicle.id),
                        tireSetRepository.observeEventsForVehicle(vehicle.id),
                        odometerRepository.observeAllForVehicle(vehicle.id),
                    ) { parts, tireSets, tireEvents, odometerEntries ->
                        buildPartsUiState(vehicle, parts, tireSets, tireEvents, odometerEntries, LocalDate.now())
                    }
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = PartsUiState(),
            )

    /** Persists a new or updated part. */
    fun savePart(params: PartParams) {
        viewModelScope.launch { partRepository.save(params) }
    }

    /**
     * «Снять»: the part leaves the car for the archive for good, with the day
     * and odometer of the removal kept next to its install point.
     */
    fun removePart(
        id: Long,
        epochDay: Long,
        odometerKm: Int?,
    ) {
        viewModelScope.launch { archivePart(id, PartStatus.REMOVED, epochDay, odometerKm) }
    }

    /**
     * «Сбросить износ»: the part is serviced in place — the same row restarts
     * its service life from today at the vehicle's current odometer, staying
     * ACTIVE with nothing archived and no new row created. The install point is
     * also the basis of part reminder decisions, so dismissals of the worn-out
     * reminder expire with the reset.
     */
    fun resetPartWear(id: Long) {
        viewModelScope.launch {
            val part = partRepository.getById(id) ?: return@launch
            if (part.status != PartStatus.ACTIVE) return@launch
            // The same "current odometer" the wear math reads: the highest logged km.
            val currentKm =
                odometerRepository
                    .observeAllForVehicle(part.vehicleId)
                    .first()
                    .maxByOrNull { it.km }
                    ?.km
            partRepository.resetWear(
                id = id,
                installedEpochDay = LocalDate.now().toEpochDay(),
                installedKm = currentKm,
            )
        }
    }

    /** Archives an ACTIVE part and returns it as it was; anything else is left alone. */
    private suspend fun archivePart(
        id: Long,
        status: PartStatus,
        epochDay: Long,
        odometerKm: Int?,
    ): PartEntity? {
        val part = partRepository.getById(id)
        if (part?.status != PartStatus.ACTIVE) return null
        partRepository.markRemoved(id, status, epochDay, odometerKm)
        recordOdometer(part.vehicleId, epochDay, odometerKm)
        return part
    }

    /**
     * Deletes a part row. Guarded to non-ACTIVE parts: an installed part's
     * install point feeds the wear math, so deleting it would corrupt wear
     * history — ACTIVE parts leave through their replace/remove lifecycle
     * instead, after which the row can be deleted. The calendar event the
     * part's reminder produced dies with the row (issue #30).
     */
    fun deletePart(id: Long) {
        viewModelScope.launch {
            val part = partRepository.getById(id) ?: return@launch
            if (part.status == PartStatus.ACTIVE) return@launch
            calendarEventCleanup.deleteEvents("part:$id:")
            partRepository.deleteById(id)
        }
    }

    /** Persists a new or updated tire set. */
    fun saveTireSet(params: TireSetParams) {
        viewModelScope.launch { tireSetRepository.save(params) }
    }

    /**
     * Installs a set: the currently installed sets (normally one) move to
     * AWAITING with their removal point recorded (swap date/odometer), so
     * their mileage freezes at the exact value; the chosen set becomes
     * INSTALLED at the given date/odometer, a TIRE_SERVICE operation is logged
     * and the odometer reading is recorded. Re-mounting also clears any stale
     * removal point from the set's previous installed span.
     *
     * NOTE: the repositories expose no cross-entity transaction, so these are
     * sequential calls — a crash mid-way can leave a partial swap (e.g. the old
     * set already awaiting but the new one not installed). Acceptable for a
     * single-user local MVP.
     */
    fun installTireSet(
        setId: Long,
        epochDay: Long,
        odometerKm: Int,
        operationTitle: String,
        oldSetToStorage: Boolean = true,
    ) {
        viewModelScope.launch {
            val vehicleId = uiState.value.vehicle?.id ?: return@launch
            val target = tireSetRepository.getById(setId) ?: return@launch
            if (!TireMileage.validateTransition(target.status.toCoreStatus(), TireStatus.INSTALLED)) return@launch

            tireSetRepository
                .getInstalledForVehicle(vehicleId)
                .filter { installed -> installed.id != target.id }
                .forEach { installed ->
                    tireSetRepository.recordRemoval(
                        id = installed.id,
                        // User's choice in the install dialog: back to storage
                        // for a future swap, or retired for good. Either way
                        // the mileage freezes at this swap's odometer.
                        status = if (oldSetToStorage) TireSetStatus.AWAITING else TireSetStatus.RETIRED,
                        removedEpochDay = epochDay,
                        removedKm = odometerKm,
                    )
                }
            tireSetRepository.save(
                TireSetParams(
                    id = target.id,
                    vehicleId = target.vehicleId,
                    brand = target.brand,
                    model = target.model,
                    size = target.size,
                    season = target.season,
                    status = TireSetStatus.INSTALLED,
                    installedEpochDay = epochDay,
                    installedKm = odometerKm,
                    notes = target.notes,
                ),
            )
            tireSetRepository.recordInstall(id = target.id, epochDay = epochDay, odometerKm = odometerKm)
            operationRepository.save(
                OperationParams(
                    vehicleId = vehicleId,
                    epochDay = epochDay,
                    odometerKm = odometerKm,
                    category = OperationCategory.TIRE_SERVICE,
                    title = operationTitle,
                ),
            )
            recordOdometer(vehicleId, epochDay, odometerKm)
        }
    }

    /**
     * A swap or a replacement is a moment the owner looked at the odometer:
     * a reading that differs from the latest one is worth keeping, it is the
     * baseline every other part's wear is measured against.
     */
    private suspend fun recordOdometer(
        vehicleId: Long,
        epochDay: Long,
        odometerKm: Int?,
    ) {
        if (odometerKm == null) return
        val latest = odometerRepository.latestForVehicle(vehicleId)
        if (latest == null || latest.km != odometerKm) {
            odometerRepository.add(
                OdometerEntryParams(vehicleId = vehicleId, epochDay = epochDay, km = odometerKm),
            )
        }
    }

    /**
     * Retires a set; retired sets can no longer change status (domain rule).
     * A set retired straight from the car gets its removal point captured
     * here — the retire dialog collects no date/odometer, so "now" and the
     * latest known odometer stand in. A stored (AWAITING) set keeps the
     * removal point its swap already recorded (or none, for never-mounted
     * and pre-v2 legacy rows).
     */
    fun retireTireSet(setId: Long) {
        viewModelScope.launch {
            val set = tireSetRepository.getById(setId) ?: return@launch
            if (!TireMileage.validateTransition(set.status.toCoreStatus(), TireStatus.RETIRED)) return@launch
            if (set.status == TireSetStatus.INSTALLED) {
                tireSetRepository.recordRemoval(
                    id = setId,
                    status = TireSetStatus.RETIRED,
                    removedEpochDay = LocalDate.now().toEpochDay(),
                    removedKm = odometerRepository.latestForVehicle(set.vehicleId)?.km,
                )
            } else {
                tireSetRepository.setStatus(setId, TireSetStatus.RETIRED)
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

/** The template the replacement form (after «Снять») starts from: everything of the source but the install point. */
internal fun PartEntity.asReplacementInstalledAt(
    epochDay: Long,
    odometerKm: Int?,
): PartParams =
    PartParams(
        vehicleId = vehicleId,
        name = name,
        tag = tag,
        installedEpochDay = epochDay,
        installedKm = odometerKm,
        intervalKm = intervalKm,
        intervalMonths = intervalMonths,
        status = PartStatus.ACTIVE,
        notes = notes,
    )

/** Assembles the Parts tab state: current odometer, pace points, wear, tire mileage. */
internal fun buildPartsUiState(
    vehicle: VehicleEntity,
    parts: List<PartEntity>,
    tireSets: List<TireSetEntity>,
    tireEvents: List<TireSetEventEntity>,
    odometerEntries: List<OdometerEntryEntity>,
    today: LocalDate,
): PartsUiState {
    val currentOdometerKm = odometerEntries.maxByOrNull { entry -> entry.km }?.km
    val odometerPoints = odometerEntries.map { entry -> OdometerPoint(epochDay = entry.epochDay, km = entry.km) }

    // Parts on the car, most worn on top. The archive keeps what each part ran
    // through before it came off — no live wear there.
    val active =
        parts
            .filter { part -> part.status == PartStatus.ACTIVE }
            .map { part -> PartUiModel(part, computePartWear(part, currentOdometerKm, odometerPoints, today)) }
            .sortedByDescending { part -> part.wear.fraction ?: -1f }
    val archived =
        parts
            .filter { part -> part.status != PartStatus.ACTIVE }
            // Most recently taken off first; parts without a removal date go last.
            .sortedWith(
                compareByDescending<PartEntity> { part ->
                    part.removedEpochDay ?: Long.MIN_VALUE
                }.thenByDescending { part -> part.id },
            ).map { part -> PartUiModel(part, untrackedWear()) }

    val eventsBySet = tireEvents.groupBy { event -> event.tireSetId }
    val tireUiModels =
        tireSets.map { set ->
            val events = eventsBySet[set.id].orEmpty()
            val history =
                events.map { event ->
                    TireHistoryPoint(epochDay = event.epochDay, installed = event.installed, km = event.km)
                }
            val retirePoint = events.lastOrNull { event -> !event.installed }
            TireSetUiModel(
                entity = set,
                mileageKm = computeTireMileageKm(set, tireSets, history, currentOdometerKm),
                retireEpochDay = retirePoint?.epochDay,
                retireKm = retirePoint?.km,
            )
        }
    return PartsUiState(
        initialLoading = false,
        vehicle = vehicle,
        currentOdometerKm = currentOdometerKm,
        odometerPoints = odometerPoints,
        parts = active,
        archivedParts = archived,
        tireSets = tireUiModels.filter { it.entity.status != TireSetStatus.RETIRED },
        retiredTires =
            tireUiModels
                .filter { it.entity.status == TireSetStatus.RETIRED }
                // Most recently written off first; sets without a recorded
                // removal (retired from storage, never mounted) go last.
                .sortedWith(
                    compareByDescending<TireSetUiModel> { it.retireEpochDay ?: Long.MIN_VALUE }
                        .thenByDescending { it.entity.id },
                ),
    )
}

/**
 * Wear of one part against its km and/or months interval — whichever dimension
 * is more consumed wins (`core/wear/Wear.kt`). Dimensions without data (no
 * interval, no install odometer, no odometer log) are neutralized by feeding a
 * zero consumption with a dummy positive interval, which [Wear] requires.
 */
internal fun computePartWear(
    part: PartEntity,
    currentOdometerKm: Int?,
    odometerPoints: List<OdometerPoint>,
    today: LocalDate,
): PartWear {
    val intervalKm = part.intervalKm
    val intervalMonths = part.intervalMonths
    val tracksDistance = intervalKm != null && part.installedKm != null && currentOdometerKm != null
    if (!tracksDistance && intervalMonths == null) return untrackedWear()

    val installedDate = LocalDate.ofEpochDay(part.installedEpochDay)
    val distanceDoneKm = distanceDoneKm(part, currentOdometerKm, tracksDistance)
    val intervalKmArg = intervalKm ?: DUMMY_INTERVAL
    val timeArgs =
        if (intervalMonths != null) {
            timeArgs(installedDate, intervalMonths, today)
        } else {
            TimeArgs(daysElapsed = 0, intervalDays = DUMMY_INTERVAL)
        }
    val dueDate = intervalMonths?.let { installedDate.plusMonths(it.toLong()) }

    return PartWear(
        tracked = true,
        fraction = Wear.overallFraction(distanceDoneKm, intervalKmArg, timeArgs.daysElapsed, timeArgs.intervalDays),
        threshold = Wear.threshold(distanceDoneKm, intervalKmArg, timeArgs.daysElapsed, timeArgs.intervalDays),
        remainingKm =
            if (tracksDistance && intervalKm != null) {
                intervalKm - distanceDoneKm
            } else {
                null
            },
        remainingDays = dueDate?.let { ChronoUnit.DAYS.between(today, it) },
        forecastEpochDay = forecastEpochDay(part, currentOdometerKm, odometerPoints, today),
    )
}

private fun untrackedWear() =
    PartWear(
        tracked = false,
        fraction = null,
        threshold = null,
        remainingKm = null,
        remainingDays = null,
        forecastEpochDay = null,
    )

private fun distanceDoneKm(
    part: PartEntity,
    currentOdometerKm: Int?,
    tracksDistance: Boolean,
): Int {
    val installedKm = part.installedKm
    val currentKm = currentOdometerKm
    return if (tracksDistance && installedKm != null && currentKm != null) {
        (currentKm - installedKm).coerceAtLeast(0)
    } else {
        0
    }
}

/** Elapsed/interval days for the time dimension, zeroed when it is absent. */
private data class TimeArgs(
    val daysElapsed: Int,
    val intervalDays: Int,
)

private fun timeArgs(
    installedDate: LocalDate,
    intervalMonths: Int,
    today: LocalDate,
): TimeArgs {
    val intervalDays =
        ChronoUnit.DAYS
            .between(installedDate, installedDate.plusMonths(intervalMonths.toLong()))
            .coerceAtLeast(1L)
            .toInt()
    val daysElapsed =
        ChronoUnit.DAYS
            .between(installedDate, today)
            .coerceAtLeast(0L)
            .toInt()
    return TimeArgs(daysElapsed = daysElapsed, intervalDays = intervalDays)
}

/** Forecast date from the driving pace, when the km interval still has room. */
private fun forecastEpochDay(
    part: PartEntity,
    currentOdometerKm: Int?,
    odometerPoints: List<OdometerPoint>,
    today: LocalDate,
): Long? {
    val installedKm = part.installedKm
    val intervalKm = part.intervalKm
    if (installedKm == null || intervalKm == null || currentOdometerKm == null) return null
    val remainingKm = intervalKm - (currentOdometerKm - installedKm).coerceAtLeast(0)
    val targetKm = installedKm + intervalKm
    return if (remainingKm > 0) {
        OdometerStats
            .projectTargetDate(odometerPoints, currentOdometerKm, targetKm, today.toKdx())
            ?.toJava()
            ?.toEpochDay()
    } else {
        null
    }
}

/**
 * Lifetime mileage of one set: every install→remove cycle of its history is
 * summed plus the still-open one (`TireMileage.lifetimeKm`). The end of the
 * open cycle is the live odometer while the set is INSTALLED; once it came
 * off, it is the removal odometer stored on the row (exact since schema v2)
 * and, for legacy rows that never got one, the smallest install odometer of
 * another set above ours — a swap mounts the next set exactly where this one
 * came off. A set with no recorded history (never mounted, or a row that
 * predates the history table) falls back to the span its row describes.
 */
internal fun computeTireMileageKm(
    tireSet: TireSetEntity,
    allSets: List<TireSetEntity>,
    history: List<TireHistoryPoint>,
    currentOdometerKm: Int?,
): Int? {
    val installedKm = tireSet.installedKm
    val derivedRemovalKm =
        allSets
            .filter { other -> other.id != tireSet.id }
            .mapNotNull { other -> other.installedKm }
            .filter { km -> installedKm != null && km > installedKm }
            .minOrNull()
    val openCycleEndKm =
        when (tireSet.status) {
            // An installed set accrues from the live odometer, whatever stale
            // removal columns a re-mounted row may still carry.
            TireSetStatus.INSTALLED -> currentOdometerKm
            TireSetStatus.AWAITING, TireSetStatus.RETIRED -> tireSet.removedKm ?: derivedRemovalKm ?: currentOdometerKm
        }
    val spanHistory =
        buildList {
            // A set that was never mounted has no span at all.
            val fromKm = installedKm ?: return@buildList
            tireSet.installedEpochDay?.let { day ->
                add(TireHistoryPoint(epochDay = day, installed = true, km = fromKm))
            }
            tireSet.removedEpochDay?.let { day ->
                add(TireHistoryPoint(epochDay = day, installed = false, km = tireSet.removedKm))
            }
        }
    return TireMileage.lifetimeKm(history.ifEmpty { spanHistory }, openCycleEndKm)
}

private fun TireSetStatus.toCoreStatus(): TireStatus =
    when (this) {
        TireSetStatus.INSTALLED -> TireStatus.INSTALLED
        TireSetStatus.AWAITING -> TireStatus.AWAITING
        TireSetStatus.RETIRED -> TireStatus.RETIRED
    }

private const val DUMMY_INTERVAL = 1
