package com.carcarehelper.app.ui.timeline

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.TimelineSettingsStore
import com.carcarehelper.app.settings.VehicleSelectionStore
import com.carcarehelper.app.ui.shell.AddVehicleDialog
import com.carcarehelper.app.ui.shell.EmptyStatePlaceholder
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.time.LocalDate

/** Timeline tab: wires repositories into [TimelineViewModel] and renders [TimelineContent]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimelineScreen(
    dependencies: TimelineDependencies,
    timelineSettingsStore: TimelineSettingsStore,
    modifier: Modifier = Modifier,
) {
    val timelineViewModel: TimelineViewModel =
        viewModel(
            factory =
                remember(dependencies, timelineSettingsStore) {
                    viewModelFactory {
                        initializer {
                            TimelineViewModel(
                                dependencies = dependencies,
                                timelineSettingsStore = timelineSettingsStore,
                            )
                        }
                    }
                },
        )
    val state = timelineViewModel.uiState.collectAsStateWithLifecycle().value

    var showOperationForm by rememberSaveable { mutableStateOf(false) }
    // Save the EDIT TARGET as an id: after process death an entity object is not
    // restorable, but the id is — resolve it against the live list instead of
    // silently reopening as a "new record" form (which duplicated rows).
    var editingOperationId by rememberSaveable { mutableStateOf<Long?>(null) }
    val editingOperation = state.operations.firstOrNull { it.id == editingOperationId }

    fun openForm(operation: OperationEntity?) {
        editingOperationId = operation?.id
        showOperationForm = true
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.timeline_title)) })
        },
        floatingActionButton = {
            if (state.vehicle != null) {
                FloatingActionButton(onClick = { openForm(null) }) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = stringResource(R.string.action_add_operation),
                    )
                }
            }
        },
    ) { innerPadding ->
        TimelineContent(
            state = state,
            actions =
                TimelineContentActions(
                    onAddVehicle = timelineViewModel::addVehicle,
                    onAddOperation = { openForm(null) },
                    onEditOperation = { operation -> openForm(operation) },
                    onUpdateOdometer = timelineViewModel::updateOdometer,
                    onFilterChange = timelineViewModel::setFilter,
                ),
            modifier = Modifier.padding(innerPadding),
        )
    }

    if (showOperationForm && state.vehicle != null) {
        OperationFormDialog(
            context =
                OperationFormContext(
                    vehicleId = state.vehicle.id,
                    editing = editingOperation,
                    presets = state.presets,
                ),
            defaults =
                OperationFormDefaults(
                    today = LocalDate.now(),
                    currentOdometerKm = state.latestOdometerKm,
                    odometerPoints = state.odometerPoints,
                ),
            onDismiss = { showOperationForm = false },
            actions =
                OperationFormActions(
                    onSave = { params ->
                        showOperationForm = false
                        timelineViewModel.saveOperation(params)
                    },
                    onLoadItems = timelineViewModel::operationItems,
                    onDelete = {
                        showOperationForm = false
                        editingOperation?.let { operation ->
                            timelineViewModel.deleteOperation(operation.id)
                        }
                    },
                ),
        )
    }
}

@Composable
internal fun TimelineContent(
    state: TimelineUiState,
    actions: TimelineContentActions,
    modifier: Modifier = Modifier,
) {
    val onAddVehicle = actions.onAddVehicle
    val onAddOperation = actions.onAddOperation
    val onEditOperation = actions.onEditOperation
    val onUpdateOdometer = actions.onUpdateOdometer
    val onFilterChange = actions.onFilterChange

    if (state.initialLoading) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
        return
    }

    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var showUpdateOdometerDialog by rememberSaveable { mutableStateOf(false) }
    if (showAddDialog) {
        AddVehicleDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { name, make, model ->
                showAddDialog = false
                onAddVehicle(name, make, model)
            },
        )
    }

    val vehicle = state.vehicle
    if (vehicle == null) {
        EmptyStatePlaceholder(
            title = stringResource(R.string.timeline_empty_title),
            text = stringResource(R.string.timeline_empty_text),
            actionText = stringResource(R.string.action_add_vehicle),
            onAction = { showAddDialog = true },
            modifier = modifier,
        )
        return
    }

    // The merged (and, when the filters are on, filtered) feed grouped by day,
    // newest day first; within a group operations come first in repository
    // order (id, i.e. most recently added first), followed by the day's
    // standalone odometer readings. Future-dated days split off into the
    // planned block above the feed (a PRESENTATION split only — odometer
    // stats, filters and the rows themselves stay untouched); the history
    // feed is then cut into LazyColumn entries: a year header whenever the
    // year changes between consecutive blocks (the very first block opens its
    // year too, so the current year is always visible).
    val todayEpochDay = remember { LocalDate.now().toEpochDay() }
    val (plannedGroups, historyGroups) =
        remember(state.rows, todayEpochDay) {
            state.rows
                .groupBy { row -> row.epochDay }
                .entries
                .sortedByDescending { group -> group.key }
                .map { group -> group.key to group.value }
                .partition { group -> group.first > todayEpochDay }
        }
    val feedEntries =
        remember(historyGroups) {
            timelineFeedEntries(historyGroups)
        }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = VEHICLE_HERO_KEY) {
            VehicleHero(
                odometerKm = state.latestOdometerKm,
                onClick = { showUpdateOdometerDialog = true },
            )
        }
        if (state.showFilters) {
            item(key = TIMELINE_FILTERS_KEY) {
                TimelineFilterBar(
                    selection = state.filterSelection,
                    years = state.filterYears,
                    kinds = state.filterKinds,
                    onSelectionChange = onFilterChange,
                    modifier = Modifier.fillParentMaxWidth(),
                )
            }
        }
        // The planned block, then the history feed (grouped as before).
        plannedBlockItems(plannedGroups, onEditOperation)
        // The empty hint describes the whole feed, so it only makes sense
        // when neither the planned block nor the history holds any rows.
        if (plannedGroups.isEmpty() && feedEntries.isEmpty()) {
            item(key = NO_OPERATIONS_KEY) {
                OperationsEmptyHint(
                    onAddOperation = onAddOperation,
                    modifier = Modifier.fillParentMaxWidth(),
                )
            }
        } else {
            feedEntries.forEach { entry ->
                when (entry) {
                    is TimelineFeedEntry.YearHeader ->
                        // Pinned while the year's blocks scroll underneath —
                        // the boundary stays visible through the whole year.
                        stickyHeader(key = entry.key) {
                            YearSeparator(year = entry.year)
                        }
                    is TimelineFeedEntry.Day ->
                        item(key = entry.key) {
                            DayBlock(
                                epochDay = entry.epochDay,
                                rows = entry.rows,
                                onEditOperation = onEditOperation,
                            )
                        }
                }
            }
        }
    }

    if (showUpdateOdometerDialog) {
        UpdateOdometerDialog(
            currentKm = state.latestOdometerKm,
            odometerPoints = state.odometerPoints,
            onDismiss = { showUpdateOdometerDialog = false },
            onSave = { km ->
                showUpdateOdometerDialog = false
                onUpdateOdometer(km)
            },
        )
    }
}

/**
 * Odometer hero at the top of the timeline: titled simply «Пробег» — the car
 * itself is named in the switcher right above, so the section says what it
 * measures, not whose. The current reading sits over
 * [MaterialTheme.colorScheme.primaryContainer]; tapping anywhere opens the
 * "update mileage" dialog.
 */
@Composable
private fun VehicleHero(
    odometerKm: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.timeline_hero_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                val odometerText =
                    odometerKm?.let { km -> stringResource(R.string.unit_km, formatNumber(km)) }
                        ?: stringResource(R.string.timeline_no_odometer)
                Text(
                    text = odometerText,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Icon(
                imageVector = Icons.Filled.Edit,
                contentDescription = stringResource(R.string.timeline_hero_edit_odometer),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(start = 16.dp),
            )
        }
    }
}

/**
 * All feed rows of one day as a single block: a quiet date header with the
 * day total, then divider-separated rows — operations and the day's
 * standalone odometer readings (no card-in-card). The block sits on
 * `surfaceContainer` so the records separate subtly from the page surface.
 * [italic] renders the rows' primary text in italic — the planned block
 * (future-dated days) uses it to read as not-yet-happened (see
 * TimelinePlannedBlock.kt).
 */
@Composable
internal fun DayBlock(
    epochDay: Long,
    rows: List<TimelineRow>,
    onEditOperation: (OperationEntity) -> Unit,
    modifier: Modifier = Modifier,
    italic: Boolean = false,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            DayBlockHeader(
                epochDay = epochDay,
                rows = rows,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            rows.forEachIndexed { index, row ->
                if (index > 0) {
                    HorizontalDivider()
                }
                when (row) {
                    is TimelineRow.Operation ->
                        OperationRow(
                            texts = operationRowTexts(row.operation),
                            onClick = { onEditOperation(row.operation) },
                            italic = italic,
                        )
                    is TimelineRow.OdometerChange -> OdometerChangeRow(km = row.entry.km, italic = italic)
                    is TimelineRow.OilCheckChange ->
                        OilCheckChangeRow(
                            km = row.km,
                            levelPercent = row.levelPercent,
                            levelDeltaPercent = row.levelDeltaPercent,
                            italic = italic,
                        )
                }
            }
        }
    }
}

@Composable
private fun DayBlockHeader(
    epochDay: Long,
    rows: List<TimelineRow>,
    modifier: Modifier = Modifier,
) {
    val dayTotal =
        rows
            .mapNotNull { row -> row.operationOrNull()?.totalCost }
            .takeIf { it.isNotEmpty() }
            ?.sum()
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = formatEpochDay(epochDay),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (dayTotal != null) {
            Text(
                text = costText(dayTotal),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OperationsEmptyHint(
    onAddOperation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.timeline_no_operations),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = stringResource(R.string.timeline_no_operations_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onAddOperation) {
            Text(stringResource(R.string.action_add_operation))
        }
    }
}

@Composable
private fun operationRowTexts(operation: OperationEntity): OperationRowTexts =
    OperationRowTexts(
        title = operation.title,
        odometerText =
            operation.odometerKm?.let { km ->
                stringResource(R.string.unit_km, formatNumber(km))
            },
        categoryLabel = operationCategoryLabel(operation.category),
        costText =
            operation.totalCost?.let { cost ->
                costText(cost)
            },
    )

@Composable
private fun operationCategoryLabel(category: OperationCategory): String =
    when (category) {
        OperationCategory.MAINTENANCE -> stringResource(R.string.category_maintenance)
        OperationCategory.REPAIR -> stringResource(R.string.category_repair)
        OperationCategory.TUNING -> stringResource(R.string.category_tuning)
        OperationCategory.TIRE_SERVICE -> stringResource(R.string.category_tire_service)
        OperationCategory.PART -> stringResource(R.string.category_part)
        OperationCategory.OTHER -> stringResource(R.string.category_other)
    }

private const val VEHICLE_HERO_KEY = "vehicle-hero"

private const val TIMELINE_FILTERS_KEY = "timeline-filters"

private const val NO_OPERATIONS_KEY = "no-operations"

@Preview(showBackground = true)
@Composable
private fun VehicleHeroPreview() {
    CarCareHelperTheme {
        VehicleHero(
            odometerKm = 120_000,
            onClick = {},
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VehicleHeroDarkPreview() {
    CarCareHelperTheme {
        VehicleHero(
            odometerKm = null,
            onClick = {},
        )
    }
}

/** The timeline feed's callbacks, bundled to keep [TimelineContent] within the parameter budget. */
internal data class TimelineContentActions(
    val onAddVehicle: (name: String, make: String, model: String) -> Unit = { _, _, _ -> },
    val onAddOperation: () -> Unit = {},
    val onEditOperation: (OperationEntity) -> Unit = {},
    val onUpdateOdometer: (km: Int) -> Unit = {},
    val onFilterChange: (TimelineFilterSelection) -> Unit = {},
)

/** Repositories the Timeline tab needs, bundled to keep [TimelineScreen]'s parameter list small. */
data class TimelineDependencies(
    val vehicleRepository: VehicleRepository,
    val odometerRepository: OdometerRepository,
    val operationRepository: OperationRepository,
    val oilRepository: OilRepository,
    /** Service presets — quick picks for the operation form's place field. */
    val servicePresetRepository: ServicePresetRepository,
    val selectionStore: VehicleSelectionStore,
)
