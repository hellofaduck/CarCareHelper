package com.carcarehelper.app.ui.shell

import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import androidx.room.Room
import com.carcarehelper.app.CarCareApp
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.notifications.rememberCalendarEventCleanup
import com.carcarehelper.app.settings.CurrencySetting
import com.carcarehelper.app.settings.CurrencySettingsStore
import com.carcarehelper.app.settings.TimelineSettingsStore
import com.carcarehelper.app.settings.VehicleSelectionStore
import com.carcarehelper.app.settings.resolveSelection
import com.carcarehelper.app.ui.parts.PartsScreen
import com.carcarehelper.app.ui.plan.PlanScreen
import com.carcarehelper.app.ui.profile.ProfileDependencies
import com.carcarehelper.app.ui.profile.ProfileScreen
import com.carcarehelper.app.ui.profile.VehicleStatsScreen
import com.carcarehelper.app.ui.profile.rememberVehicleAttachments
import com.carcarehelper.app.ui.services.ServicesScreen
import com.carcarehelper.app.ui.settings.SettingsScreen
import com.carcarehelper.app.ui.settings.WhatsNewDialog
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.ui.timeline.TimelineDependencies
import com.carcarehelper.app.ui.timeline.TimelineScreen
import com.carcarehelper.app.update.ChangelogDisplayPolicy
import com.carcarehelper.app.update.ReleaseNotes
import com.carcarehelper.app.update.UpdateSettingsStore
import com.carcarehelper.app.update.installedVersionName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * App shell: the shared vehicle switcher top bar, Material 3 bottom navigation
 * with five tabs rendered via Navigation 3, and the profile dialog opened from
 * the switcher's pencil.
 *
 * Repositories default to the app's [com.carcarehelper.app.AppContainer]; tests and
 * previews inject their own instances (e.g. backed by an in-memory database).
 */
@Composable
fun AppShell(
    dependencies: TimelineDependencies = rememberDefaultTimelineDependencies(),
    timelineSettingsStore: TimelineSettingsStore = defaultAppContainer().timelineSettingsStore,
    currencySettingsStore: CurrencySettingsStore = defaultAppContainer().currencySettingsStore,
) {
    val vehicleRepository = dependencies.vehicleRepository
    val odometerRepository = dependencies.odometerRepository
    val operationRepository = dependencies.operationRepository
    val oilRepository = dependencies.oilRepository
    val servicePresetRepository = dependencies.servicePresetRepository
    val selectionStore = dependencies.selectionStore
    val topLevelBackStack = remember { TopLevelBackStack<Any>(TopLevelRoute.Timeline) }
    val scope = rememberCoroutineScope()

    // The currency symbol every cost display formats with (display-only —
    // amounts are never converted); the Settings card persists through the
    // same store, so a pick re-renders every cost live.
    val currency by currencySettingsStore.currency.collectAsStateWithLifecycle()

    // Null until the first database emission — keeps the switcher from
    // flashing the "no car" fallback during startup.
    val vehicles by vehicleRepository
        .observeAll()
        .collectAsStateWithLifecycle(initialValue = null)
    val selectedId by selectionStore.selection.collectAsStateWithLifecycle()
    val selectedVehicle = resolveSelection(selectedId, vehicles.orEmpty())

    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var showProfile by rememberSaveable { mutableStateOf(false) }
    var showStats by rememberSaveable { mutableStateOf(false) }

    CompositionLocalProvider(LocalCurrencySymbol provides currency.symbol) {
        // «What's new» after an update: hosted at the shell root so it overlays
        // every tab; the store is read once per composition (see [WhatsNewGate]).
        WhatsNewGate(updateSettingsStore = defaultAppContainer().updateSettingsStore)

        if (showAddDialog) {
            AddVehicleDialog(
                onDismiss = { showAddDialog = false },
                onConfirm = { name, make, model ->
                    showAddDialog = false
                    scope.launch {
                        val newId =
                            vehicleRepository.save(
                                VehicleParams(
                                    name = name,
                                    make = make,
                                    model = model,
                                    createdAtEpochDay = LocalDate.now().toEpochDay(),
                                ),
                            )
                        selectionStore.setSelectedVehicleId(newId)
                    }
                },
            )
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                VehicleSwitcherBar(
                    vehicles = vehicles,
                    selected = selectedVehicle,
                    actions =
                        VehicleSwitcherActions(
                            onSelect = { selectionStore.setSelectedVehicleId(it) },
                            onOpenStats = { showStats = true },
                            onEditProfile = { showProfile = true },
                            onAddVehicle = { showAddDialog = true },
                        ),
                )
            },
            bottomBar = {
                NavigationBar {
                    TOP_LEVEL_ROUTES.forEach { route ->
                        NavigationBarItem(
                            selected = route == topLevelBackStack.topLevelKey,
                            onClick = { topLevelBackStack.addTopLevel(route) },
                            icon = { Icon(imageVector = route.icon, contentDescription = null) },
                            label = { Text(stringResource(route.labelRes)) },
                        )
                    }
                }
            },
        ) { innerPadding ->
            ShellRoutes(
                backStack = topLevelBackStack.backStack,
                onBack = { topLevelBackStack.removeLast() },
                dependencies = dependencies,
                timelineSettingsStore = timelineSettingsStore,
                modifier = Modifier.padding(innerPadding),
            )
        }

        if (showProfile && selectedVehicle != null) {
            ProfileScreen(
                dependencies =
                    ProfileDependencies(
                        vehicleRepository = vehicleRepository,
                        selectionStore = selectionStore,
                        odometerRepository = odometerRepository,
                        operationRepository = operationRepository,
                        oilRepository = oilRepository,
                        insuranceRepository = defaultAppContainer().insuranceRepository,
                        plannedMaintenanceRepository = defaultAppContainer().plannedMaintenanceRepository,
                        partRepository = defaultAppContainer().partRepository,
                        attachments = rememberVehicleAttachments(),
                        calendarEventCleanup = rememberCalendarEventCleanup(),
                    ),
                onDismiss = { showProfile = false },
            )
        }
        if (showStats && selectedVehicle != null) {
            VehicleStatsScreen(
                dependencies =
                    ProfileDependencies(
                        vehicleRepository = vehicleRepository,
                        selectionStore = selectionStore,
                        odometerRepository = odometerRepository,
                        operationRepository = operationRepository,
                        oilRepository = oilRepository,
                        insuranceRepository = defaultAppContainer().insuranceRepository,
                        plannedMaintenanceRepository = defaultAppContainer().plannedMaintenanceRepository,
                        partRepository = defaultAppContainer().partRepository,
                        attachments = rememberVehicleAttachments(),
                        calendarEventCleanup = rememberCalendarEventCleanup(),
                    ),
                onDismiss = { showStats = false },
            )
        }
    }
}

@Composable
private fun defaultAppContainer() = (LocalContext.current.applicationContext as CarCareApp).container

/**
 * The five top-level routes of the shell, extracted from [AppShell] to keep
 * it readable: the Navigation 3 display over the back stack, each entry wired
 * to its dependencies.
 */
@Composable
private fun ShellRoutes(
    backStack: List<Any>,
    onBack: () -> Unit,
    dependencies: TimelineDependencies,
    timelineSettingsStore: TimelineSettingsStore,
    modifier: Modifier = Modifier,
) {
    NavDisplay(
        backStack = backStack,
        onBack = onBack,
        modifier = modifier,
        entryProvider =
            entryProvider {
                entry<TopLevelRoute.Timeline> {
                    TimelineScreen(
                        dependencies = dependencies,
                        timelineSettingsStore = timelineSettingsStore,
                    )
                }
                entry<TopLevelRoute.Parts> { PartsScreen() }
                entry<TopLevelRoute.Plan> { PlanScreen() }
                entry<TopLevelRoute.Services> { ServicesScreen() }
                entry<TopLevelRoute.Settings> { SettingsScreen() }
            },
    )
}

/**
 * The post-update «What's new» gate of the shell: reads the offline changelog
 * cache and the installed version ONCE per composition (remember, not per
 * recomposition) and opens [WhatsNewDialog] when the pure policy
 * ([com.carcarehelper.app.update.ChangelogDisplayPolicy]) says the cache
 * belongs to the installed version and was never shown for it. Dismissal
 * marks the version shown — the dialog never repeats for it. Lightweight by
 * design: no ViewModel behind it, the store call is synchronous SharedPreferences.
 */
@Composable
private fun WhatsNewGate(updateSettingsStore: UpdateSettingsStore) {
    val context = LocalContext.current
    val (cachedChangelog, installedVersion) =
        remember(updateSettingsStore, context) {
            updateSettingsStore.cachedChangelog() to context.installedVersionName()
        }
    var showWhatsNew by rememberSaveable {
        mutableStateOf(
            ChangelogDisplayPolicy.shouldShow(
                cached = cachedChangelog,
                installedVersionName = installedVersion,
                lastShownVersionName = updateSettingsStore.lastShownChangelogVersion(),
            ),
        )
    }
    if (showWhatsNew && cachedChangelog != null) {
        WhatsNewDialog(
            versionName = installedVersion,
            notes = ReleaseNotes.forDisplay(cachedChangelog.notes).orEmpty(),
            onDismiss = {
                showWhatsNew = false
                updateSettingsStore.setLastShownChangelogVersion(installedVersion)
            },
        )
    }
}

/** The production wiring, so [MainActivity] can call [AppShell] with no arguments. */
@Composable
private fun rememberDefaultTimelineDependencies(): TimelineDependencies {
    val container = defaultAppContainer()
    return remember(container) {
        TimelineDependencies(
            vehicleRepository = container.vehicleRepository,
            odometerRepository = container.odometerRepository,
            operationRepository = container.operationRepository,
            oilRepository = container.oilRepository,
            servicePresetRepository = container.servicePresetRepository,
            selectionStore = container.vehicleSelectionStore,
        )
    }
}

/** Repositories and stores for previewing the shell without touching the real database. */
private data class PreviewRepositories(
    val dependencies: TimelineDependencies,
    val timelineSettingsStore: TimelineSettingsStore,
    val currencySettingsStore: CurrencySettingsStore,
)

@Composable
private fun rememberPreviewRepositories(): PreviewRepositories {
    val context = LocalContext.current
    return remember {
        val db =
            Room
                .inMemoryDatabaseBuilder(context, CarCareDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        PreviewRepositories(
            dependencies =
                TimelineDependencies(
                    vehicleRepository = VehicleRepository(db.vehicleDao()),
                    odometerRepository = OdometerRepository(db.odometerDao()),
                    operationRepository = OperationRepository(db.operationDao()),
                    oilRepository = OilRepository(db.oilCheckDao, db.oilReminderDao),
                    servicePresetRepository = ServicePresetRepository(db.servicePresetDao()),
                    selectionStore = PreviewVehicleSelectionStore(),
                ),
            timelineSettingsStore = PreviewTimelineSettingsStore(),
            currencySettingsStore = PreviewCurrencySettingsStore(),
        )
    }
}

/** In-memory selection store so previews never touch real SharedPreferences. */
private class PreviewVehicleSelectionStore : VehicleSelectionStore {
    private val flow = MutableStateFlow<Long?>(null)

    override val selection: StateFlow<Long?> = flow.asStateFlow()

    override fun setSelectedVehicleId(vehicleId: Long?) {
        flow.value = vehicleId
    }
}

/** In-memory timeline settings store so previews never touch real SharedPreferences. */
private class PreviewTimelineSettingsStore : TimelineSettingsStore {
    private val odometerFlow = MutableStateFlow(true)

    override val showOdometerChanges: StateFlow<Boolean> = odometerFlow.asStateFlow()

    override fun setShowOdometerChanges(show: Boolean) {
        odometerFlow.value = show
    }

    private val filtersFlow = MutableStateFlow(false)

    override val showTimelineFilters: StateFlow<Boolean> = filtersFlow.asStateFlow()

    override fun setShowTimelineFilters(show: Boolean) {
        filtersFlow.value = show
    }
}

/** In-memory currency settings store so previews never touch real SharedPreferences. */
private class PreviewCurrencySettingsStore : CurrencySettingsStore {
    private val currencyFlow = MutableStateFlow(CurrencySetting.DEFAULT)

    override val currency: StateFlow<CurrencySetting> = currencyFlow.asStateFlow()

    override fun set(currency: CurrencySetting) {
        currencyFlow.value = currency
    }
}

@Preview(showBackground = true)
@Composable
private fun AppShellPreview() {
    val repositories = rememberPreviewRepositories()
    CarCareHelperTheme {
        AppShell(
            dependencies = repositories.dependencies,
            timelineSettingsStore = repositories.timelineSettingsStore,
            currencySettingsStore = repositories.currencySettingsStore,
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AppShellDarkPreview() {
    val repositories = rememberPreviewRepositories()
    CarCareHelperTheme {
        AppShell(
            dependencies = repositories.dependencies,
            timelineSettingsStore = repositories.timelineSettingsStore,
            currencySettingsStore = repositories.currencySettingsStore,
        )
    }
}
