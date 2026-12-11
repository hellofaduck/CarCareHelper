package com.carcarehelper.app.ui.timeline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carcarehelper.app.core.odometer.OdometerPoint
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.OilCheckEntity
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.OperationItemEntity
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.repository.MaintenanceRepository
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.settings.TimelineSettingsStore
import com.carcarehelper.app.settings.resolveSelection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * UI state of the Timeline tab; a null [vehicle] means the first-run empty
 * state. The vehicle follows the top switcher selection (falls back to the
 * first vehicle of the garage). Internal — [rows] reuses the module-private
 * [TimelineRow] model.
 */
internal data class TimelineUiState(
    val initialLoading: Boolean = true,
    val vehicle: VehicleEntity? = null,
    val latestOdometerKm: Int? = null,
    val odometerPoints: List<OdometerPoint> = emptyList(),
    /** ALL operations of the car — the edit-form target resolves against these. */
    val operations: List<OperationEntity> = emptyList(),
    /** Oil checks of the car — the ones with an odometer feed combined rows. */
    val oilChecks: List<OilCheckEntity> = emptyList(),
    /**
     * Standalone odometer readings that get their own feed rows: empty when
     * the "show odometer changes" setting is off, and never containing a
     * reading an operation of the same day already carries on its row.
     */
    val odometerChanges: List<OdometerEntryEntity> = emptyList(),
    /** Service presets — quick picks for the operation form's place field. */
    val presets: List<ServicePresetEntity> = emptyList(),
    /** Whether the optional filter dropdowns render under the hero. */
    val showFilters: Boolean = false,
    /**
     * The filter selection the dropdowns show: the user's pick coerced to the
     * options the current rows actually offer ([TimelineUiState.filterYears] /
     * [TimelineUiState.filterKinds]) — a stale pick silently means «все».
     */
    val filterSelection: TimelineFilterSelection = TimelineFilterSelection.ALL,
    /** Distinct years present in the feed, newest first. */
    val filterYears: List<Int> = emptyList(),
    /** Distinct row kinds present in the feed, stable order. */
    val filterKinds: List<TimelineRowKind> = emptyList(),
    /**
     * The merged feed rows after the (optional) filters: what the day-grouped
     * list renders. Unfiltered while the "show timeline filters" option is off.
     */
    val rows: List<TimelineRow> = emptyList(),
)

/** The settings booleans and the dropdown picks riding along with each feed emission. */
private data class TimelineInputs(
    val showOdometerChanges: Boolean,
    val showFilters: Boolean,
    val filterSelection: TimelineFilterSelection,
)

/**
 * Pre-rendered display strings of one operation row (the day block shows the
 * date). [maintenanceBadge] is non-null only for a «ТО» event — the row shows
 * it as a badge next to the title.
 */
internal data class OperationRowTexts(
    val title: String,
    val odometerText: String?,
    val categoryLabel: String,
    val costText: String?,
    val maintenanceBadge: String?,
)

@OptIn(ExperimentalCoroutinesApi::class)
class TimelineViewModel(
    private val dependencies: TimelineDependencies,
    private val timelineSettingsStore: TimelineSettingsStore,
) : ViewModel() {
    private val vehicleRepository = dependencies.vehicleRepository

    private val odometerRepository = dependencies.odometerRepository

    private val operationRepository = dependencies.operationRepository

    private val maintenanceRepository = dependencies.maintenanceRepository

    private val oilRepository = dependencies.oilRepository

    // The dropdowns' picks; null means «все». Held in the ViewModel so the
    // selection survives configuration changes.
    private val filterYearFlow = MutableStateFlow<Int?>(null)
    private val filterKindFlow = MutableStateFlow<TimelineRowKind?>(null)

    private val filterSelectionFlow =
        combine(filterYearFlow, filterKindFlow) { year, kind -> TimelineFilterSelection(year, kind) }

    // The two setting flows and the dropdown picks bundled into one input, so
    // the per-vehicle combine stays within a typed overload below.
    private val inputsFlow: Flow<TimelineInputs> =
        combine(
            timelineSettingsStore.showOdometerChanges,
            timelineSettingsStore.showTimelineFilters,
            filterSelectionFlow,
        ) { showOdometerChanges, showFilters, filterSelection ->
            TimelineInputs(showOdometerChanges, showFilters, filterSelection)
        }

    internal val uiState: StateFlow<TimelineUiState> =
        combine(
            vehicleRepository.observeAll(),
            dependencies.selectionStore.selection,
        ) { vehicles, selectedId -> resolveSelection(selectedId, vehicles) }
            .flatMapLatest { vehicle ->
                if (vehicle == null) {
                    flowOf(TimelineUiState(initialLoading = false))
                } else {
                    combine(
                        odometerRepository.observeAllForVehicle(vehicle.id),
                        operationRepository.observeAllForVehicle(vehicle.id),
                        oilRepository.observeChecksForVehicle(vehicle.id),
                        inputsFlow,
                        dependencies.servicePresetRepository.observeAll(),
                    ) { odometerEntries, operations, oilChecks, inputs, presets ->
                        timelineUiState(
                            vehicle = vehicle,
                            odometerEntries = odometerEntries,
                            operations = operations,
                            oilChecks = oilChecks,
                            inputs = inputs,
                            presets = presets,
                        )
                    }
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = TimelineUiState(),
            )

    /** Applies a new pick from the year / work-type dropdowns (null = «все»). */
    internal fun setFilter(selection: TimelineFilterSelection) {
        filterYearFlow.value = selection.year
        filterKindFlow.value = selection.kind
    }

    /** Persists a new vehicle from the minimal add-vehicle dialog. */
    fun addVehicle(
        name: String,
        make: String,
        model: String,
    ) {
        viewModelScope.launch {
            vehicleRepository.save(
                VehicleParams(
                    name = name,
                    make = make,
                    model = model,
                    createdAtEpochDay = LocalDate.now().toEpochDay(),
                ),
            )
        }
    }

    /**
     * Records a new odometer reading entered from the timeline hero, stamped
     * with today's date. Silently skipped when the km equals the latest entry
     * (no new information).
     */
    fun updateOdometer(km: Int) {
        val vehicleId = uiState.value.vehicle?.id ?: return
        viewModelScope.launch {
            val latest = odometerRepository.latestForVehicle(vehicleId)
            if (latest?.km == km) return@launch
            odometerRepository.add(
                OdometerEntryParams(
                    vehicleId = vehicleId,
                    epochDay = LocalDate.now().toEpochDay(),
                    km = km,
                ),
            )
        }
    }

    /**
     * Upserts an operation, replaces its works/parts item rows and records its
     * odometer reading. The entry is skipped when the km equals the latest one
     * (no new information).
     *
     * A «ТО» event ([OperationParams.isMaintenance]) goes through
     * [MaintenanceRepository.saveMaintenance] instead: the row, its item rows
     * and the wear reset of the vehicle's routine parts are one Room
     * transaction there.
     *
     * NOTE: no cross-entity transaction exists across the repositories beyond
     * that, so the odometer recording stays a sequential follow-up call — a
     * crash in between leaves the operation without its odometer entry.
     * Acceptable for a single-user local MVP.
     */
    fun saveOperation(params: OperationParams) {
        viewModelScope.launch {
            if (params.isMaintenance) {
                maintenanceRepository.saveMaintenance(params)
            } else {
                val operationId = operationRepository.save(params)
                // The form always supplies the current row set: empty means the
                // table was removed, which must also clear stored rows.
                operationRepository.saveItems(operationId, params.items)
            }
            val km = params.odometerKm
            if (km != null) {
                val latest = odometerRepository.latestForVehicle(params.vehicleId)
                if (latest == null || latest.km != km) {
                    odometerRepository.add(
                        OdometerEntryParams(
                            vehicleId = params.vehicleId,
                            epochDay = params.epochDay,
                            km = km,
                        ),
                    )
                }
            }
        }
    }

    /** Item rows of one operation (the form's table mode loads them on open). */
    suspend fun operationItems(operationId: Long): List<OperationItemEntity> =
        operationRepository.getItemsForOperation(operationId)

    /** Deletes an operation record; parts that referenced it keep their rows (no FK). */
    fun deleteOperation(id: Long) {
        viewModelScope.launch { operationRepository.deleteById(id) }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

/**
 * Assembles one feed emission into UI state; file-level so the pure logic
 * (merge, filter, option lists) stays out of the ViewModel class budget.
 * Filtering only applies while the "show timeline filters" option is on; a
 * selection whose value the current rows no longer offer silently counts as
 * «все» instead of hiding the whole feed.
 */
private fun timelineUiState(
    vehicle: VehicleEntity,
    odometerEntries: List<OdometerEntryEntity>,
    operations: List<OperationEntity>,
    oilChecks: List<OilCheckEntity>,
    inputs: TimelineInputs,
    presets: List<ServicePresetEntity>,
): TimelineUiState {
    val changes =
        if (inputs.showOdometerChanges) {
            standaloneOdometerChanges(odometerEntries, operations)
        } else {
            emptyList()
        }
    val allRows = timelineRows(operations, changes, oilChecks)
    val years = timelineFilterYears(allRows)
    val kinds = timelineFilterKinds(allRows)
    val selection = coerceTimelineFilter(inputs.filterSelection, years, kinds)
    return TimelineUiState(
        initialLoading = false,
        vehicle = vehicle,
        latestOdometerKm = odometerEntries.maxByOrNull { entry -> entry.km }?.km,
        odometerPoints =
            odometerEntries.map { entry ->
                OdometerPoint(epochDay = entry.epochDay, km = entry.km)
            },
        operations = operations,
        oilChecks = oilChecks,
        odometerChanges = changes,
        presets = presets,
        showFilters = inputs.showFilters,
        filterSelection = selection,
        filterYears = years,
        filterKinds = kinds,
        rows = if (inputs.showFilters) filterTimelineRows(allRows, selection) else allRows,
    )
}

/**
 * Odometer readings that get their own feed rows: every entry except the
 * ones an operation of the same day already carries as its odometer —
 * those would only duplicate what the operation row shows.
 */
private fun standaloneOdometerChanges(
    entries: List<OdometerEntryEntity>,
    operations: List<OperationEntity>,
): List<OdometerEntryEntity> {
    val carriedByOperations =
        operations
            .mapNotNull { operation -> operation.odometerKm?.let { km -> operation.epochDay to km } }
            .toSet()
    return entries.filter { entry -> (entry.epochDay to entry.km) !in carriedByOperations }
}
