package com.carcarehelper.app.ui.services

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.carcarehelper.app.CarCareApp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.ui.plan.PresetFormDialog
import com.carcarehelper.app.ui.shell.EmptyStatePlaceholder
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.ui.timeline.formatEpochDay
import com.carcarehelper.app.ui.timeline.formatNumber

/** Repositories the Services tab needs, bundled to keep [ServicesScreen]'s parameters small. */
data class ServicesDependencies(
    val servicePresetRepository: ServicePresetRepository,
    val operationRepository: OperationRepository,
)

/**
 * Services tab: the user's workshops with contacts and a maps hand-off; a tap
 * on a service opens its work history (timeline operations recorded at that
 * place). Creating and editing reuses the Plan tab's [PresetFormDialog] — the
 * same rows feed both tabs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServicesScreen(
    modifier: Modifier = Modifier,
    dependencies: ServicesDependencies = rememberDefaultServicesDependencies(),
) {
    val servicesViewModel: ServicesViewModel =
        viewModel(
            factory =
                remember(dependencies) {
                    viewModelFactory {
                        initializer {
                            ServicesViewModel(
                                servicePresetRepository = dependencies.servicePresetRepository,
                                operationRepository = dependencies.operationRepository,
                            )
                        }
                    }
                },
        )
    val state = servicesViewModel.uiState.collectAsStateWithLifecycle().value
    val context = LocalContext.current

    // The form target as an id (0 = a new service): after process death an
    // entity object is not restorable, the id resolves against the live list.
    var presetFormTargetId by rememberSaveable { mutableStateOf<Long?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.services_title)) })
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { presetFormTargetId = 0L }) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = stringResource(R.string.action_add_service),
                )
            }
        },
    ) { innerPadding ->
        if (state.services.isEmpty()) {
            EmptyStatePlaceholder(
                title = stringResource(R.string.services_empty_title),
                text = stringResource(R.string.services_empty_text),
                actionText = stringResource(R.string.action_add_service),
                onAction = { presetFormTargetId = 0L },
                modifier = Modifier.padding(innerPadding),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items = state.services, key = { service -> service.id }) { service ->
                    ServiceCard(
                        service = service,
                        onOpenHistory = { servicesViewModel.openHistory(service.id) },
                        onEdit = { presetFormTargetId = service.id },
                        onOpenInMaps = { openInMaps(context, service) },
                    )
                }
            }
        }
    }

    val editingService =
        presetFormTargetId
            ?.takeIf { it > 0L }
            ?.let { id -> state.services.firstOrNull { it.id == id } }
    if (presetFormTargetId != null) {
        PresetFormDialog(
            editing = editingService,
            onDismiss = { presetFormTargetId = null },
            onConfirm = { input ->
                presetFormTargetId = null
                servicesViewModel.saveService(input)
            },
            onDelete = {
                editingService?.let { service -> servicesViewModel.deleteService(service.id) }
                presetFormTargetId = null
            },
        )
    }

    // The work history opens as a full-screen dialog on top of the list —
    // same pattern as the timeline's record form; the tab's back press stays
    // with the bottom navigation.
    val historyService = state.historyService
    if (historyService != null) {
        ServiceHistoryDialog(
            service = historyService,
            history = state.history,
            onDismiss = servicesViewModel::closeHistory,
        )
    }
}

/** Opens the service in the maps app: its direct link, else a geo query from the address. */
private fun openInMaps(
    context: Context,
    service: ServicePresetEntity,
) {
    val uriString = mapsTargetUri(service.mapsUrl, service.address) ?: return
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString))
    // No maps app installed (rare) — tell the user instead of crashing.
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, R.string.services_no_maps_app, Toast.LENGTH_SHORT).show()
    }
}

/** One service in the list: contacts on the left, edit at the right, maps below. */
@Composable
private fun ServiceCard(
    service: ServicePresetEntity,
    onOpenHistory: () -> Unit,
    onEdit: () -> Unit,
    onOpenInMaps: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onOpenHistory,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = service.name,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    service.address?.let { address ->
                        Text(
                            text = address,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    service.contact?.let { contact ->
                        Text(
                            text = contact,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = stringResource(R.string.services_edit_cd),
                    )
                }
            }
            if (mapsTargetUri(service.mapsUrl, service.address) != null) {
                TextButton(onClick = onOpenInMaps, modifier = Modifier.padding(top = 4.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Place,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                    Text(stringResource(R.string.services_open_in_maps))
                }
            }
        }
    }
}

/**
 * The works recorded at one service, newest first: date, title and the
 * odometer of every visit, across all vehicles (a service is not tied to one
 * car). A full-screen dialog over the list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServiceHistoryDialog(
    service: ServicePresetEntity,
    history: List<ServiceWork>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            modifier = modifier,
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.services_history_title, service.name)) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.services_history_back_cd),
                            )
                        }
                    },
                )
            },
        ) { innerPadding ->
            if (history.isEmpty()) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(R.string.services_history_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(R.string.services_history_empty_text),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                    contentPadding = PaddingValues(16.dp),
                ) {
                    itemsIndexed(history) { index, work ->
                        if (index > 0) {
                            HorizontalDivider()
                        }
                        Column(modifier = Modifier.padding(vertical = 12.dp)) {
                            Text(
                                text = formatEpochDay(work.epochDay),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = work.title,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            work.odometerKm?.let { km ->
                                Text(
                                    text = stringResource(R.string.unit_km, formatNumber(km)),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberDefaultServicesDependencies(): ServicesDependencies {
    val container = (LocalContext.current.applicationContext as CarCareApp).container
    return remember(container) {
        ServicesDependencies(
            servicePresetRepository = container.servicePresetRepository,
            operationRepository = container.operationRepository,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ServiceCardPreview() {
    CarCareHelperTheme {
        ServiceCard(
            service =
                ServicePresetEntity(
                    id = 1L,
                    name = "Автосервис на Садовой",
                    contact = "+7 900 000-00-00",
                    address = "ул. Садовая, 1",
                    typicalWork = "Замена масла",
                    mapsUrl = "https://yandex.ru/maps/?pt=30.3,59.9&z=16",
                ),
            onOpenHistory = {},
            onEdit = {},
            onOpenInMaps = {},
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ServiceCardDarkPreview() {
    CarCareHelperTheme {
        ServiceCard(
            service =
                ServicePresetEntity(
                    id = 2L,
                    name = "Шиномонтаж напротив",
                    address = "ул. Гаражная, 2",
                ),
            onOpenHistory = {},
            onEdit = {},
            onOpenInMaps = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ServiceHistoryDialogPreview() {
    CarCareHelperTheme {
        ServiceHistoryDialog(
            service = ServicePresetEntity(id = 1L, name = "Автосервис на Садовой"),
            history =
                listOf(
                    ServiceWork(epochDay = 20_100, title = "Замена масла", odometerKm = 120_000),
                    ServiceWork(epochDay = 19_900, title = "Замена колодок", odometerKm = 118_400),
                ),
            onDismiss = {},
        )
    }
}
