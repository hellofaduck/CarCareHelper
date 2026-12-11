package com.carcarehelper.app.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.carcarehelper.app.R
import com.carcarehelper.app.data.repository.OilOverview
import kotlinx.coroutines.flow.flowOf

/**
 * Full-screen dialog with everything measured ABOUT the car, opened by the
 * bar-chart button in the top switcher: the oil level checks card and the
 * statistics card. Read-mostly — the vehicle's own fields, documents and the
 * danger zone live in [ProfileScreen] behind the pencil.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VehicleStatsScreen(
    dependencies: ProfileDependencies,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val profileViewModel: ProfileViewModel =
        viewModel(
            factory =
                remember(dependencies) {
                    viewModelFactory {
                        initializer {
                            ProfileViewModel(dependencies)
                        }
                    }
                },
        )
    val state = profileViewModel.uiState.collectAsStateWithLifecycle().value
    // The oil card keeps its OWN Room stream (composition-scoped): folding a
    // sixth flow into the uiState combine made the pipeline fragile under
    // Robolectric, and the card needs nothing but the selected car's id.
    val vehicleId = state.vehicle?.id
    val oilOverview by
        remember(vehicleId) {
            if (vehicleId == null) {
                flowOf(OilOverview(emptyList(), null))
            } else {
                dependencies.oilRepository.observeOverviewForVehicle(vehicleId)
            }
        }.collectAsStateWithLifecycle(initialValue = OilOverview(emptyList(), null))

    var showingOilCheckDialog by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        VehicleStatsContent(
            state = state,
            oil = oilOverview,
            onClose = onDismiss,
            actions =
                ProfileVehicleActions(
                    onOilIntervalChange = { interval ->
                        state.vehicle?.let { vehicle ->
                            profileViewModel.setOilReminderInterval(vehicle.id, interval)
                        }
                    },
                    onOilIntervalKmChange = { km ->
                        state.vehicle?.let { vehicle ->
                            profileViewModel.setOilReminderIntervalKm(vehicle.id, km)
                        }
                    },
                    onOilRecordCheckRequested = { showingOilCheckDialog = true },
                    onDeleteOilCheck = profileViewModel::deleteOilCheck,
                ),
            modifier = modifier,
        )
    }

    if (showingOilCheckDialog) {
        val vehicle = state.vehicle
        if (vehicle != null) {
            OilCheckDialog(
                onDismiss = { showingOilCheckDialog = false },
                onSave = { input ->
                    showingOilCheckDialog = false
                    profileViewModel.recordOilCheck(vehicle.id, input)
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VehicleStatsContent(
    state: ProfileUiState,
    oil: OilOverview,
    onClose: () -> Unit,
    actions: ProfileVehicleActions = ProfileVehicleActions(),
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.vehicle_stats_screen_title)) },
                navigationIcon = {
                    TextButton(onClick = onClose) {
                        Text(stringResource(R.string.action_close))
                    }
                },
            )
        },
    ) { innerPadding ->
        val vehicle = state.vehicle
        if (vehicle == null) {
            Box(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OilCheckSection(
                intervalDays = oil.reminderIntervalDays,
                intervalKm = oil.reminderIntervalKm,
                checks = oil.checks,
                actions =
                    OilCheckActions(
                        onIntervalChange = actions.onOilIntervalChange,
                        onIntervalKmChange = actions.onOilIntervalKmChange,
                        onRecordCheck = actions.onOilRecordCheckRequested,
                        onDeleteCheck = actions.onDeleteOilCheck,
                    ),
            )
            VehicleStatsSection(stats = state.stats)
        }
    }
}
