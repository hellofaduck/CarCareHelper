package com.carcarehelper.app.ui.profile

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carcarehelper.app.core.odometer.OdometerPoint
import com.carcarehelper.app.core.odometer.OdometerStats
import com.carcarehelper.app.core.stats.CostEntry
import com.carcarehelper.app.core.stats.CostStats
import com.carcarehelper.app.data.db.entity.AttachmentEntity
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.repository.AttachmentParams
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilCheckParams
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.notifications.CalendarEventCleanup
import com.carcarehelper.app.settings.VehicleSelectionStore
import com.carcarehelper.app.settings.resolveSelection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Full profile as entered in [VehicleProfileForm]. */
data class VehicleFormInput(
    val name: String,
    val make: String,
    val model: String,
    val year: Int? = null,
    val vin: String? = null,
    val stsNumber: String? = null,
)

/** Aggregated spend and mileage numbers for the statistics section. */
data class VehicleStatsUiState(
    val hasExpenses: Boolean = false,
    val totalCost: Long = 0L,
    /** Year to total, most recent year first. */
    val byYear: List<Pair<Int, Long>> = emptyList(),
    /** Kilometres driven per year, from the odometer log; same shape as [byYear]. */
    val kmByYear: List<Pair<Int, Int>> = emptyList(),
    /** Category enum name to total, top 3 (localized in the UI layer). */
    val topCategories: List<Pair<String, Long>> = emptyList(),
    /** Place to total, top 3. */
    val topPlaces: List<Pair<String, Long>> = emptyList(),
    /**
     * Max minus min of the odometer log — distance covered while tracking.
     * Null until at least two readings exist: with a single point the span is
     * always 0 km, which reads as a broken stat rather than a real value.
     */
    val mileageLoggedKm: Int? = null,
)

/** UI state of the profile screen; a null [vehicle] covers the empty garage. */
data class ProfileUiState(
    val initialLoading: Boolean = true,
    val vehicle: VehicleEntity? = null,
    /** СТС front-side photo, at most the latest one. */
    val stsFront: AttachmentEntity? = null,
    /** СТС back-side photo, at most the latest one. */
    val stsBack: AttachmentEntity? = null,
    /** Pre-two-sided-SТС attachments (generic VEHICLE files) kept visible. */
    val otherAttachments: List<AttachmentEntity> = emptyList(),
    val stats: VehicleStatsUiState = VehicleStatsUiState(),
    /** How many timeline records the car has — the delete confirm names it. */
    val operationsCount: Int = 0,
)

/** Collaborators of [ProfileViewModel] bundled to keep constructors small. */
data class ProfileDependencies(
    val vehicleRepository: VehicleRepository,
    val selectionStore: VehicleSelectionStore,
    val odometerRepository: OdometerRepository,
    val operationRepository: OperationRepository,
    val oilRepository: OilRepository,
    /** The vehicle's policies — their attachment files die with the car too. */
    val insuranceRepository: InsuranceRepository,
    /** The vehicle's plans — their reminder events die with the car too. */
    val plannedMaintenanceRepository: PlannedMaintenanceRepository,
    /** The vehicle's wear parts — same event lifecycle when the car goes. */
    val partRepository: PartRepository,
    val attachments: VehicleAttachments,
    /** Deletes the calendar events tracked for permanently deleted rows. */
    val calendarEventCleanup: CalendarEventCleanup = CalendarEventCleanup { },
)

/**
 * Machine-scoped half of the former VehicleViewModel: the profile screen of
 * the vehicle currently selected in the top switcher (documents + statistics),
 * without the app-level settings (those moved to SettingsViewModel).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileViewModel(
    dependencies: ProfileDependencies,
) : ViewModel() {
    private val vehicleRepository = dependencies.vehicleRepository

    private val selectionStore = dependencies.selectionStore

    private val attachments = dependencies.attachments

    private val attachmentRepository = dependencies.attachments.repository

    private val attachmentSaver = dependencies.attachments.saver

    private val oilRepository = dependencies.oilRepository
    private val odometerRepository = dependencies.odometerRepository
    private val insuranceRepository = dependencies.insuranceRepository
    private val plannedMaintenanceRepository = dependencies.plannedMaintenanceRepository
    private val partRepository = dependencies.partRepository
    private val calendarEventCleanup = dependencies.calendarEventCleanup

    /** One-shot signal that an attachment copy failed; the screen shows a toast. */
    val attachmentFailures = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val uiState: StateFlow<ProfileUiState> =
        combine(
            vehicleRepository.observeAll(),
            dependencies.selectionStore.selection,
        ) { vehicles, selectedId -> resolveSelection(selectedId, vehicles) }
            .flatMapLatest { vehicle ->
                if (vehicle == null) {
                    flowOf(ProfileUiState(initialLoading = false))
                } else {
                    combine(
                        dependencies.odometerRepository.observeAllForVehicle(vehicle.id),
                        dependencies.operationRepository.observeAllForVehicle(vehicle.id),
                        attachmentRepository.observeFor(AttachmentOwnerType.STS_FRONT, vehicle.id),
                        attachmentRepository.observeFor(AttachmentOwnerType.STS_BACK, vehicle.id),
                        attachmentRepository.observeFor(AttachmentOwnerType.VEHICLE, vehicle.id),
                    ) { odometerEntries, operations, stsFront, stsBack, others ->
                        ProfileUiState(
                            initialLoading = false,
                            vehicle = vehicle,
                            stsFront = stsFront.lastOrNull(),
                            stsBack = stsBack.lastOrNull(),
                            otherAttachments = others,
                            stats = statsOf(odometerEntries, operations),
                            operationsCount = operations.size,
                        )
                    }
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = ProfileUiState(),
            )

    /**
     * Deletes the car for good. The database cascades every child row —
     * records, consumables, tire sets with their history, insurances, plans,
     * odometer log, oil checks with their reminder config — while the
     * attachment FILES go first, hand in hand with their rows: the car's own
     * (СТС + generic) ones, and — because the cascade takes the policy rows
     * silently — every insurance's attachments too, one policy at a time.
     * Notification stores need no cleanup: their keys carry the row ids, which
     * auto-increment never reuses, so stale entries stay inert (and the
     * shown-keys store caps itself). The selection of the deleted car clears,
     * and the switcher falls back to the first car left.
     */
    fun deleteVehicle(vehicle: VehicleEntity) {
        viewModelScope.launch {
            for (ownerType in VEHICLE_ATTACHMENT_OWNERS) {
                deleteAttachmentsOf(ownerType, vehicle.id)
            }
            insuranceRepository
                .getForVehicle(vehicle.id)
                .forEach { insurance ->
                    deleteAttachmentsOf(AttachmentOwnerType.INSURANCE, insurance.id)
                    calendarEventCleanup.deleteEvents("insurance:${insurance.id}:")
                }
            // Plans and parts cascade away with the vehicle row; their reminder
            // events must go too, so collect the doomed ids BEFORE the delete.
            plannedMaintenanceRepository
                .getAll()
                .filter { it.vehicleId == vehicle.id }
                .forEach { plan -> calendarEventCleanup.deleteEvents("plan:${plan.id}:") }
            partRepository
                .observeAllForVehicle(vehicle.id)
                .first()
                .forEach { part -> calendarEventCleanup.deleteEvents("part:${part.id}:") }
            calendarEventCleanup.deleteEvents("oil:${vehicle.id}:")
            vehicleRepository.deleteById(vehicle.id)
            if (selectionStore.selection.value == vehicle.id) {
                selectionStore.setSelectedVehicleId(null)
            }
        }
    }

    /** Deletes the attachment files of one owner, then the rows themselves. */
    private suspend fun deleteAttachmentsOf(
        ownerType: AttachmentOwnerType,
        ownerId: Long,
    ) {
        attachmentRepository.getFor(ownerType, ownerId).forEach { row ->
            attachments.fileRemover.delete(row.fileName)
        }
        attachmentRepository.deleteForOwner(ownerType, ownerId)
    }

    /** Updates the full profile of [existing], keeping its creation date. */
    fun saveProfile(
        existing: VehicleEntity,
        input: VehicleFormInput,
    ) {
        viewModelScope.launch {
            vehicleRepository.save(
                VehicleParams(
                    id = existing.id,
                    name = input.name,
                    make = input.make,
                    model = input.model,
                    year = input.year,
                    vin = input.vin,
                    stsNumber = input.stsNumber,
                    createdAtEpochDay = existing.createdAtEpochDay,
                ),
            )
        }
    }

    /**
     * Persists the oil check reminder interval; null turns the reminder off —
     * the config row dies with it, and so does the calendar event the
     * reminder produced (issue #30). A newly recorded check resets the
     * countdown whatever the interval is.
     */
    fun setOilReminderInterval(
        vehicleId: Long,
        intervalDays: Int?,
    ) {
        viewModelScope.launch {
            if (intervalDays == null) {
                calendarEventCleanup.deleteEvents("oil:$vehicleId:")
            }
            oilRepository.setReminderInterval(vehicleId, intervalDays)
        }
    }

    /**
     * Persists the optional mileage interval of the oil reminder; null clears
     * it. No-op while the reminder itself is off — there is no config row to
     * extend, and a km cadence never runs on its own.
     */
    fun setOilReminderIntervalKm(
        vehicleId: Long,
        intervalKm: Int?,
    ) {
        viewModelScope.launch { oilRepository.setReminderIntervalKm(vehicleId, intervalKm) }
    }

    /** Writes one recorded oil level check into the car's history. */
    fun recordOilCheck(
        vehicleId: Long,
        input: OilCheckInput,
    ) {
        viewModelScope.launch {
            oilRepository.recordCheck(
                OilCheckParams(
                    vehicleId = vehicleId,
                    epochDay = input.epochDay,
                    odometerKm = input.odometerKm,
                    levelPercent = input.levelPercent,
                ),
            )
            // A reading ABOVE the car's current one also moves the odometer
            // log in the background — the timeline then shows the combined
            // "level + mileage" row for this check.
            val km = input.odometerKm ?: return@launch
            val latest = odometerRepository.latestForVehicle(vehicleId)
            if (latest == null || km > latest.km) {
                odometerRepository.add(
                    OdometerEntryParams(
                        vehicleId = vehicleId,
                        epochDay = input.epochDay,
                        km = km,
                    ),
                )
            }
        }
    }

    /** Drops a mistyped oil check from the car's history. */
    fun deleteOilCheck(id: Long) {
        viewModelScope.launch { oilRepository.deleteCheck(id) }
    }

    /** Copies a picked СТС photo of [side] into private storage and registers it. */
    fun attachStsPhoto(
        vehicleId: Long,
        uri: Uri,
        side: AttachmentOwnerType,
    ) {
        require(side == AttachmentOwnerType.STS_FRONT || side == AttachmentOwnerType.STS_BACK) {
            "not a СТС side: $side"
        }
        viewModelScope.launch {
            val prefix = if (side == AttachmentOwnerType.STS_FRONT) STS_FRONT_PREFIX else STS_BACK_PREFIX
            val saved = attachmentSaver.save(uri, prefix, mimeType = null)
            if (saved == null) {
                attachmentFailures.tryEmit(Unit)
            } else {
                attachmentRepository.add(
                    AttachmentParams(
                        ownerType = side,
                        ownerId = vehicleId,
                        fileName = saved.fileName,
                        mimeType = saved.mimeType,
                        createdAtEpochDay = LocalDate.now().toEpochDay(),
                    ),
                )
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val STS_FRONT_PREFIX = "doc-sts-front"
        const val STS_BACK_PREFIX = "doc-sts-back"

        /** The attachment owner types whose rows belong to the car itself. */
        val VEHICLE_ATTACHMENT_OWNERS =
            listOf(AttachmentOwnerType.STS_FRONT, AttachmentOwnerType.STS_BACK, AttachmentOwnerType.VEHICLE)
    }
}

/** Folds the operation log and odometer log into display-ready stats. */
internal fun statsOf(
    odometerEntries: List<OdometerEntryEntity>,
    operations: List<OperationEntity>,
): VehicleStatsUiState {
    val costEntries =
        operations.mapNotNull { operation ->
            costOf(operation)?.let { cost ->
                CostEntry(
                    epochDay = operation.epochDay,
                    category = operation.category.name,
                    place = operation.place,
                    totalCost = cost,
                )
            }
        }
    val maxKm = odometerEntries.maxOfOrNull { it.km }
    val minKm = odometerEntries.minOfOrNull { it.km }
    val byYear = CostStats.byYear(costEntries)
    val yearRows = byYear.entries.sortedByDescending { it.key }.map { it.key to it.value }
    val kmYearRows =
        OdometerStats
            .kmByYear(odometerEntries.map { entry -> OdometerPoint(entry.epochDay, entry.km) })
            .sortedByDescending { (year, _) -> year }
    val categoryRows =
        CostStats
            .byCategory(costEntries)
            .entries
            .take(TOP_N)
            .map { it.key to it.value }
    val placeRows = CostStats.byPlace(costEntries, topN = TOP_N).entries.map { it.key to it.value }
    return VehicleStatsUiState(
        hasExpenses = costEntries.isNotEmpty(),
        totalCost = CostStats.total(costEntries),
        byYear = yearRows,
        kmByYear = kmYearRows,
        topCategories = categoryRows,
        topPlaces = placeRows,
        mileageLoggedKm =
            if (maxKm != null && minKm != null && odometerEntries.size >= MIN_ODOMETER_POINTS_FOR_SPAN) {
                maxKm - minKm
            } else {
                null
            },
    )
}

/** Explicit total, else the sum of parts+labor when at least one is present. */
private fun costOf(operation: OperationEntity): Long? {
    operation.totalCost?.let { return it }
    val parts = operation.partsCost
    val labor = operation.laborCost
    return if (parts == null && labor == null) {
        null
    } else {
        (parts ?: 0L) + (labor ?: 0L)
    }
}

private const val TOP_N = 3

/** A mileage span needs at least two distinct odometer points to be meaningful. */
private const val MIN_ODOMETER_POINTS_FOR_SPAN = 2
