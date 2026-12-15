package com.carcarehelper.app.ui.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.carcarehelper.app.CarCareApp
import com.carcarehelper.app.R
import com.carcarehelper.app.notifications.rememberCalendarEventCleanup

/**
 * Parts tab: wear parts ("Детали") and tire sets ("Резина") for the vehicle
 * selected in the top switcher. Parts that came off live in a collapsed
 * archive below the active ones. [dependencies] default to the app's
 * [com.carcarehelper.app.AppContainer]; tests and previews inject their own bundle.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PartsScreen(
    modifier: Modifier = Modifier,
    dependencies: PartsDependencies = rememberDefaultPartsDependencies(),
) {
    val partsViewModel: PartsViewModel =
        viewModel(
            factory =
                remember(dependencies) {
                    viewModelFactory {
                        initializer {
                            PartsViewModel(dependencies)
                        }
                    }
                },
        )
    val state = partsViewModel.uiState.collectAsStateWithLifecycle().value
    val dialogs = rememberSaveable(saver = PartsDialogState.Saver) { PartsDialogState() }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.parts_title)) })
        },
    ) { innerPadding ->
        PartsContent(
            state = state,
            actions = dialogs.contentActions(onResetWear = partsViewModel::resetPartWear),
            modifier = Modifier.padding(innerPadding),
        )
    }
    PartDialogs(state = state, dialogs = dialogs, viewModel = partsViewModel)
    TireDialogs(state = state, dialogs = dialogs, viewModel = partsViewModel)
}

/** Actions of [PartsContent] bundled to keep its parameter list small. */
data class PartsContentActions(
    val onAddPart: () -> Unit,
    val onAddTireSet: () -> Unit,
    val onInstallTireSet: (Long) -> Unit,
    val onRetireTireSet: (Long) -> Unit,
    val onEditPart: (Long) -> Unit = {},
    val onEditTireSet: (Long) -> Unit = {},
    val onResetWear: (Long) -> Unit = {},
    val onRemovePart: (Long) -> Unit = {},
    val onDeletePart: (Long) -> Unit = {},
)

@Composable
internal fun PartsContent(
    state: PartsUiState,
    actions: PartsContentActions,
    modifier: Modifier = Modifier,
) {
    val onAddPart = actions.onAddPart
    val onAddTireSet = actions.onAddTireSet
    val onInstallTireSet = actions.onInstallTireSet
    val onRetireTireSet = actions.onRetireTireSet
    val onEditPart = actions.onEditPart
    val onEditTireSet = actions.onEditTireSet
    val onResetWear = actions.onResetWear
    val onRemovePart = actions.onRemovePart
    val onDeletePart = actions.onDeletePart
    // The archive opens on request only; a collapsed list of replaced parts
    // keeps the active ones in view. The retired tires hide the same way.
    var archiveExpanded by rememberSaveable { mutableStateOf(false) }
    var retiredExpanded by rememberSaveable { mutableStateOf(false) }
    val archivedParts = state.archivedParts
    val retiredTires = state.retiredTires
    when {
        state.initialLoading -> {
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        state.vehicle == null -> {
            NoVehicleHint(modifier = modifier)
        }
        else -> {
            LazyColumn(
                modifier = modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = PARTS_HEADER_KEY) {
                    SectionHeader(
                        title = stringResource(R.string.parts_section_parts),
                        addActionLabel = stringResource(R.string.action_add_part),
                        onAdd = onAddPart,
                    )
                }
                if (state.parts.isEmpty()) {
                    item(key = PARTS_EMPTY_KEY) {
                        SectionEmptyHint(
                            title = stringResource(R.string.parts_list_empty_title),
                            text = stringResource(R.string.parts_list_empty_text),
                            modifier = Modifier.fillParentMaxWidth(),
                        )
                    }
                } else {
                    items(items = state.parts, key = { part -> "part-${part.entity.id}" }) { part ->
                        PartCard(
                            part = part,
                            onEdit = { onEditPart(part.entity.id) },
                            onResetWear = { onResetWear(part.entity.id) },
                            onRemove = { onRemovePart(part.entity.id) },
                        )
                    }
                }
                if (archivedParts.isNotEmpty()) {
                    item(key = ARCHIVE_HEADER_KEY) {
                        ArchiveHeader(
                            count = archivedParts.size,
                            expanded = archiveExpanded,
                            onToggle = { archiveExpanded = !archiveExpanded },
                        )
                    }
                    if (archiveExpanded) {
                        items(items = archivedParts, key = { part -> "archived-part-${part.entity.id}" }) { part ->
                            PartCard(
                                part = part,
                                onEdit = { onEditPart(part.entity.id) },
                                onDelete = { onDeletePart(part.entity.id) },
                            )
                        }
                    }
                }
                item(key = TIRES_HEADER_KEY) {
                    SectionHeader(
                        title = stringResource(R.string.parts_section_tires),
                        addActionLabel = stringResource(R.string.action_add_tire_set),
                        onAdd = onAddTireSet,
                    )
                }
                if (state.tireSets.isEmpty() && retiredTires.isEmpty()) {
                    item(key = TIRES_EMPTY_KEY) {
                        SectionEmptyHint(
                            title = stringResource(R.string.tires_list_empty_title),
                            text = stringResource(R.string.tires_list_empty_text),
                            modifier = Modifier.fillParentMaxWidth(),
                        )
                    }
                } else {
                    items(items = state.tireSets, key = { set -> "tire-${set.entity.id}" }) { set ->
                        TireSetCard(
                            set = set,
                            onInstall = { onInstallTireSet(set.entity.id) },
                            onRetire = { onRetireTireSet(set.entity.id) },
                            onEdit = { onEditTireSet(set.entity.id) },
                        )
                    }
                }
                if (retiredTires.isNotEmpty()) {
                    item(key = RETIRED_HEADER_KEY) {
                        RetiredHeader(
                            count = retiredTires.size,
                            expanded = retiredExpanded,
                            onToggle = { retiredExpanded = !retiredExpanded },
                        )
                    }
                    if (retiredExpanded) {
                        retiredItems(retiredTires, onEditTireSet)
                    }
                }
            }
        }
    }
}

/** The expandable «Списанная резина» section: a count header, then the retired cards. */
private fun LazyListScope.retiredItems(
    retiredTires: List<TireSetUiModel>,
    onEditTireSet: (Long) -> Unit,
) {
    items(items = retiredTires, key = { set -> "retired-tire-${set.entity.id}" }) { set ->
        TireSetCard(
            set = set,
            onInstall = {},
            onRetire = {},
            onEdit = { onEditTireSet(set.entity.id) },
        )
    }
}

@Composable
private fun SectionHeader(
    title: String,
    addActionLabel: String,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onAdd) {
            Icon(imageVector = Icons.Filled.Add, contentDescription = addActionLabel)
        }
    }
}

/**
 * The archive's collapsed header: "Архив (N)" on a full-width text button
 * with the chevron standing for its state.
 */
@Composable
private fun ArchiveHeader(
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(onClick = onToggle, modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.parts_archive_title, count),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = stringResource(R.string.parts_archive_toggle_cd),
        )
    }
}

/**
 * The retired tires' collapsed header, same interaction as the archive:
 * "Списанная резина (N)" until tapped.
 */
@Composable
private fun RetiredHeader(
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(onClick = onToggle, modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.tires_retired_title, count),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = stringResource(R.string.tires_retired_toggle_cd),
        )
    }
}

@Composable
private fun SectionEmptyHint(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun NoVehicleHint(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.parts_no_vehicle_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun defaultAppContainer() = (LocalContext.current.applicationContext as CarCareApp).container

/** Parts dependencies wired from the app container's repositories. */
@Composable
private fun rememberDefaultPartsDependencies(): PartsDependencies {
    val container = defaultAppContainer()
    val calendarEventCleanup = rememberCalendarEventCleanup()
    return remember(container, calendarEventCleanup) {
        PartsDependencies(
            vehicleRepository = container.vehicleRepository,
            selectionStore = container.vehicleSelectionStore,
            partRepository = container.partRepository,
            tireSetRepository = container.tireSetRepository,
            odometerRepository = container.odometerRepository,
            operationRepository = container.operationRepository,
            calendarEventCleanup = calendarEventCleanup,
        )
    }
}

private const val PARTS_HEADER_KEY = "parts-header"

private const val PARTS_EMPTY_KEY = "parts-empty"

private const val TIRES_HEADER_KEY = "tires-header"

private const val TIRES_EMPTY_KEY = "tires-empty"

private const val ARCHIVE_HEADER_KEY = "parts-archive-header"

private const val RETIRED_HEADER_KEY = "tires-retired-header"
