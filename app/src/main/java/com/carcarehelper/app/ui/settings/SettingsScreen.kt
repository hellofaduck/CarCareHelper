package com.carcarehelper.app.ui.settings

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.work.WorkManager
import com.carcarehelper.app.AppContainer
import com.carcarehelper.app.CarCareApp
import com.carcarehelper.app.R
import com.carcarehelper.app.backup.BackupController
import com.carcarehelper.app.backup.BackupRestorer
import com.carcarehelper.app.backup.RestoreRestarter
import com.carcarehelper.app.data.importing.LegacyImporter
import com.carcarehelper.app.data.importing.MyCarImportRepositories
import com.carcarehelper.app.data.importing.MyCarImporter
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.notifications.ReminderScheduler
import com.carcarehelper.app.settings.AppLanguage
import com.carcarehelper.app.settings.CurrencySetting
import com.carcarehelper.app.settings.LanguageSettingsController
import com.carcarehelper.app.settings.ThemeSetting
import com.carcarehelper.app.settings.VehicleSelectionStore
import com.carcarehelper.app.update.CachedChangelog
import com.carcarehelper.app.update.ChangelogDisplayPolicy
import com.carcarehelper.app.update.ReleaseNotes
import com.carcarehelper.app.update.UpdateController
import com.carcarehelper.app.update.UpdateSettingsStore
import com.carcarehelper.app.update.UpdateState
import com.carcarehelper.app.update.UpdateUiEvent
import com.carcarehelper.app.update.installedVersionName

/**
 * Inputs of the self-update card: the controller's machine state, the
 * persisted automatic-updates switch and the installed version line. Grouped
 * so the composable's parameter list stays short.
 */
data class UpdateCardState(
    val state: UpdateState = UpdateState.Idle,
    val autoUpdateEnabled: Boolean = false,
    val currentVersion: String = "",
)

/** Display state of the Settings cards. */
data class SettingsCardsState(
    val backup: BackupUiState = BackupUiState(),
    val import: ImportUiState = ImportUiState(),
    val update: UpdateCardState = UpdateCardState(),
    val theme: ThemeSetting = ThemeSetting.SYSTEM,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val showOdometerChanges: Boolean = true,
    val showTimelineFilters: Boolean = false,
    val currency: CurrencySetting = CurrencySetting.DEFAULT,
)

/** Actions the Settings cards can trigger; the defaults are no-ops for previews. */
internal data class SettingsActions(
    val onChooseFolder: () -> Unit = {},
    val onBackupNow: () -> Unit = {},
    val onDisable: () -> Unit = {},
    val onRestore: () -> Unit = {},
    val onConfirmRestore: () -> Unit = {},
    val onCancelRestore: () -> Unit = {},
    val onImportCsv: () -> Unit = {},
    val onImportJson: () -> Unit = {},
    val onDismissResult: () -> Unit = {},
    val onUpdateCheck: () -> Unit = {},
    val onToggleAutoUpdate: (Boolean) -> Unit = {},
    val onUpdateDownload: () -> Unit = {},
    val onUpdateInstall: () -> Unit = {},
    val onSelectTheme: (ThemeSetting) -> Unit = {},
    val onSelectLanguage: (AppLanguage) -> Unit = {},
    val onToggleOdometerChanges: (Boolean) -> Unit = {},
    val onToggleTimelineFilters: (Boolean) -> Unit = {},
    val onSelectCurrency: (CurrencySetting) -> Unit = {},
)

/**
 * Settings tab: the app-scoped cards that used to live on the Vehicle tab —
 * Appearance (theme), Backup (Drive), Data (CSV + MyCar JSON import) and
 * Timeline (odometer rows in the feed). The CSV import target follows the
 * vehicle selected in the top switcher; MyCar JSON import creates its own
 * vehicles.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    modifier: Modifier = Modifier,
    vehicleRepository: VehicleRepository = appContainer().vehicleRepository,
    selectionStore: VehicleSelectionStore = appContainer().vehicleSelectionStore,
    backupController: BackupController = rememberBackupController(),
    importPipeline: ImportPipeline = rememberDefaultImportPipeline(),
    updateController: UpdateController = rememberUpdateController(),
) {
    val localeApplier = appContainer().localeApplier
    val languageSettings = remember(localeApplier) { LanguageSettingsController(localeApplier) }
    val settingsViewModel =
        rememberSettingsViewModel(
            vehicleRepository = vehicleRepository,
            selectionStore = selectionStore,
            backupController = backupController,
            backupRestorer = appContainer().backupRestorer,
        )
    val state = settingsViewModel.uiState.collectAsStateWithLifecycle().value
    val backupState = settingsViewModel.backupState.collectAsStateWithLifecycle().value
    val importState = settingsViewModel.importState.collectAsStateWithLifecycle().value
    val themeSetting = settingsViewModel.themeSetting.collectAsStateWithLifecycle().value
    val appLanguage = languageSettings.language.collectAsStateWithLifecycle().value
    val showOdometerChanges = settingsViewModel.showOdometerChanges.collectAsStateWithLifecycle().value
    val showTimelineFilters = settingsViewModel.showTimelineFilters.collectAsStateWithLifecycle().value
    // The cost-display currency rides its store directly (no ViewModel seam —
    // same as the auto-update switch below): display-only, AppShell collects
    // the same store into the currency composition local.
    val currencySettingsStore = appContainer().currencySettingsStore
    val currency = currencySettingsStore.currency.collectAsStateWithLifecycle().value
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    // The update card is always rendered; only the silent startup check is
    // gated (persisted opt-in flag + slug placeholder — see UpdateConfig).
    val updateState = updateController.state.collectAsStateWithLifecycle().value
    // The opt-in switch for automatic updates is persisted in the update
    // settings store; the local state mirrors it so the switch flips at once.
    val updateSettingsStore = appContainer().updateSettingsStore
    var autoUpdateEnabled by remember { mutableStateOf(updateSettingsStore.autoUpdateEnabled()) }
    val currentVersion = remember(context) { context.installedVersionName() }
    // Manual-check «What's new» host — see [upToDateWhatsNewToShow].
    var upToDateWhatsNew by remember { mutableStateOf<CachedChangelog?>(null) }

    SettingsEventCollectors(
        settingsViewModel = settingsViewModel,
        context = context,
        snackbarHostState = snackbarHostState,
        updateController = updateController,
        onUpToDate = { upToDateWhatsNew = upToDateWhatsNewToShow(updateSettingsStore, currentVersion) },
    )

    val pickers = rememberSettingsPickers(settingsViewModel, importPipeline)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.settings_title)) })
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        SettingsContent(
            state =
                SettingsCardsState(
                    backup = backupState,
                    import = importState,
                    update =
                        UpdateCardState(
                            state = updateState,
                            autoUpdateEnabled = autoUpdateEnabled,
                            currentVersion = currentVersion,
                        ),
                    theme = themeSetting,
                    language = appLanguage,
                    showOdometerChanges = showOdometerChanges,
                    showTimelineFilters = showTimelineFilters,
                    currency = currency,
                ),
            actions =
                SettingsActions(
                    onChooseFolder = pickers.chooseBackupFolder,
                    onBackupNow = settingsViewModel::backupNow,
                    onDisable = {
                        backupState.treeUri?.let { treeUri -> releasePersistedGrant(context, treeUri) }
                        settingsViewModel.disableBackup()
                    },
                    onRestore = pickers.restoreBackup,
                    onConfirmRestore = { settingsViewModel.decideRestore(true) },
                    onCancelRestore = { settingsViewModel.decideRestore(false) },
                    onImportCsv = pickers.importCsv,
                    onImportJson = pickers.importJson,
                    onDismissResult = settingsViewModel::dismissImportResult,
                    onUpdateCheck = { updateController.checkNow() },
                    onToggleAutoUpdate = { enabled ->
                        updateSettingsStore.setAutoUpdateEnabled(enabled)
                        autoUpdateEnabled = enabled
                    },
                    onUpdateDownload = { updateController.download() },
                    onUpdateInstall = { updateController.install() },
                    onSelectTheme = settingsViewModel::setThemeSetting,
                    onSelectLanguage = languageSettings::set,
                    onToggleOdometerChanges = { settingsViewModel.updateTimelineSettings(showOdometerChanges = it) },
                    onToggleTimelineFilters = { settingsViewModel.updateTimelineSettings(showTimelineFilters = it) },
                    onSelectCurrency = currencySettingsStore::set,
                ),
            modifier = Modifier.fillMaxSize().padding(innerPadding),
        )
    }

    upToDateWhatsNew?.let { cached ->
        UpToDateWhatsNewDialog(cached, currentVersion, updateSettingsStore) { upToDateWhatsNew = null }
    }
}

/**
 * The manual-check «What's new» gate: a check that reports up to date is also
 * the first moment the INSTALLED version's notes can land in the offline
 * changelog cache — a sideloaded install never ran a Found check for its own
 * version ([com.carcarehelper.app.update.UpdateController] writes the cache
 * before emitting the event). Reads the store synchronously at event time
 * (SharedPreferences, same pattern as the shell gate) and returns the cached
 * changelog when the pure policy
 * ([com.carcarehelper.app.update.ChangelogDisplayPolicy]) says the installed
 * version's notes were never shown; null otherwise (blank notes included —
 * the policy refuses them).
 */
private fun upToDateWhatsNewToShow(
    store: UpdateSettingsStore,
    installedVersionName: String,
): CachedChangelog? =
    store.cachedChangelog()?.takeIf {
        ChangelogDisplayPolicy.shouldShow(
            cached = it,
            installedVersionName = installedVersionName,
            lastShownVersionName = store.lastShownChangelogVersion(),
        )
    }

/**
 * Renders the manual-check «What's new» dialog with the same processed notes
 * the shell gate shows; dismissal marks the version shown through [store] —
 * the same once-per-version marker the shell gate writes, so the gate and
 * this host dedupe naturally.
 */
@Composable
private fun UpToDateWhatsNewDialog(
    cached: CachedChangelog,
    versionName: String,
    store: UpdateSettingsStore,
    onDismiss: () -> Unit,
) {
    WhatsNewDialog(
        versionName = versionName,
        notes = ReleaseNotes.forDisplay(cached.notes).orEmpty(),
        onDismiss = {
            store.setLastShownChangelogVersion(versionName)
            onDismiss()
        },
    )
}

/** The app-level cards, stacked; exposed for previews and tests. */
@Composable
internal fun SettingsContent(
    state: SettingsCardsState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BackupSection(
            state = state.backup,
            onChooseFolder = actions.onChooseFolder,
            onBackupNow = actions.onBackupNow,
            onDisable = actions.onDisable,
            onRestore = actions.onRestore,
        )
        ImportSection(
            state = state.import,
            onImportCsv = actions.onImportCsv,
            onImportJson = actions.onImportJson,
            onDismissResult = actions.onDismissResult,
        )
        UpdateSection(
            card = state.update,
            onCheck = actions.onUpdateCheck,
            onToggleAutoUpdate = actions.onToggleAutoUpdate,
            onDownload = actions.onUpdateDownload,
            onInstall = actions.onUpdateInstall,
        )
        AppearanceSection(
            setting = state.theme,
            onSelect = actions.onSelectTheme,
        )
        LanguageSection(
            language = state.language,
            onSelect = actions.onSelectLanguage,
        )
        TimelineSection(
            showOdometerChanges = state.showOdometerChanges,
            showTimelineFilters = state.showTimelineFilters,
            onToggleOdometerChanges = actions.onToggleOdometerChanges,
            onToggleTimelineFilters = actions.onToggleTimelineFilters,
        )
        CurrencySection(
            currency = state.currency,
            onSelect = actions.onSelectCurrency,
        )
    }

    state.backup.restore.pending?.let { staged ->
        RestoreConfirmDialog(
            plan = staged.plan,
            onReplace = actions.onConfirmRestore,
            onCancel = actions.onCancelRestore,
        )
    }
}

/** The app's manual-DI container of the running process (same on every call). */
@Composable
internal fun appContainer(): AppContainer = (LocalContext.current.applicationContext as CarCareApp).container

/** The app-lifetime update controller (memoized so card state survives navigation). */
@Composable
private fun rememberUpdateController(): UpdateController {
    val container = appContainer()
    return remember(container) { container.updateController() }
}

/** Subscribes the screen to the ViewModel's one-shot flows (snackbars). */
@Composable
private fun SettingsEventCollectors(
    settingsViewModel: SettingsViewModel,
    context: Context,
    snackbarHostState: SnackbarHostState,
    updateController: UpdateController,
    onUpToDate: () -> Unit,
) {
    LaunchedEffect(settingsViewModel) {
        settingsViewModel.backupEvents.collect { event ->
            snackbarHostState.showSnackbar(backupEventMessage(context, event))
        }
    }

    LaunchedEffect(settingsViewModel) {
        settingsViewModel.importEvents.collect { event ->
            val message =
                when (event) {
                    ImportUiEvent.Failed -> R.string.import_read_failed
                }
            snackbarHostState.showSnackbar(context.getString(message))
        }
    }

    // Update outcomes (manual check / download / install — the silent startup
    // check never emits events). An up-to-date outcome may also open the
    // cached-notes What's-new dialog (see the host at the screen root).
    LaunchedEffect(updateController) {
        updateController.events.collect { event ->
            if (event is UpdateUiEvent.UpToDate) onUpToDate()
            snackbarHostState.showSnackbar(updateEventMessage(context, event))
        }
    }

    LaunchedEffect(settingsViewModel) {
        settingsViewModel.restoreEvents.collect { event ->
            when (event) {
                // The staged swap succeeded (the event is only emitted after
                // performRestore returned). Killing the process is the point:
                // every repository still holds DAOs of the replaced database.
                // The relaunch goes through RestoreRestarter — an alarm-started
                // activity is the only launch that works once the process is
                // gone; when scheduling fails, the toast asks for a manual
                // reopen instead of promising a restart that will not happen.
                RestoreUiEvent.Restored -> RestoreRestarter(context).exitAfterRestore()
                RestoreUiEvent.Invalid ->
                    snackbarHostState.showSnackbar(context.getString(R.string.backup_restore_result_invalid))
                is RestoreUiEvent.Failed ->
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.backup_restore_result_failed, event.message),
                    )
            }
        }
    }
}

private const val ZIP_MIME_TYPE = "application/zip"
private const val OCTET_STREAM_MIME_TYPE = "application/octet-stream"
private const val JSON_MIME_TYPE = "application/json"
private const val TEXT_MIME_TYPE = "text/*"

private val JSON_PICKER_MIME_TYPES = arrayOf(JSON_MIME_TYPE, OCTET_STREAM_MIME_TYPE, TEXT_MIME_TYPE)

/** The Settings tab's storage pickers, grouped (all launch lazily). */
private data class SettingsPickers(
    val importCsv: () -> Unit,
    val importJson: () -> Unit,
    val chooseBackupFolder: () -> Unit,
    val restoreBackup: () -> Unit,
)

/**
 * The four storage pickers of the Settings tab, moved out of the screen body
 * to keep it readable: the CSV import target, the MyCar JSON import target,
 * the backup folder and the restore zip (each with its provider-mimetype
 * rationale at the registration site).
 */
@Composable
private fun rememberSettingsPickers(
    settingsViewModel: SettingsViewModel,
    importPipeline: ImportPipeline,
): SettingsPickers {
    val context = LocalContext.current

    // text/* rather than text/csv: providers serve legacy exports with odd
    // mimetypes, and GetContent matches a single type string only.
    val csvPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) {
                val stream =
                    runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
                settingsViewModel.importFile(stream, ImportFormat.CSV, importPipeline)
            }
        }

    // OpenDocument rather than GetContent: providers serve MyCar backups as
    // application/json, octet-stream or plain text, and GetContent matches a
    // single mime type only.
    val jsonPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                val stream =
                    runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
                settingsViewModel.importFile(stream, ImportFormat.MY_CAR_JSON, importPipeline)
            }
        }

    val backupFolderPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                // Persist the grant across reboots; providers that do not offer
                // it keep working for as long as the process lives.
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }
                settingsViewModel.chooseBackupFolder(uri)
            }
        }

    // OpenDocument rather than GetContent: the backup zips are served as
    // either application/zip or application/octet-stream depending on the
    // provider, and GetContent matches a single mime type only.
    val restorePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            settingsViewModel.startRestore(uri?.toString())
        }

    return SettingsPickers(
        importCsv = { csvPicker.launch("text/*") },
        importJson = { jsonPicker.launch(JSON_PICKER_MIME_TYPES) },
        chooseBackupFolder = { backupFolderPicker.launch(null) },
        restoreBackup = { restorePicker.launch(arrayOf(ZIP_MIME_TYPE, OCTET_STREAM_MIME_TYPE)) },
    )
}

/**
 * The app-scoped Settings ViewModel over the injected seams; the theme/timeline
 * stores come from the container (no screen-level seam ever overrode them).
 */
@Composable
private fun rememberSettingsViewModel(
    vehicleRepository: VehicleRepository,
    selectionStore: VehicleSelectionStore,
    backupController: BackupController,
    backupRestorer: BackupRestorer,
): SettingsViewModel {
    val themeSettingsStore = appContainer().themeSettingsStore
    val timelineSettingsStore = appContainer().timelineSettingsStore
    return viewModel(
        factory =
            remember(
                vehicleRepository,
                selectionStore,
                backupController,
                backupRestorer,
                themeSettingsStore,
                timelineSettingsStore,
            ) {
                viewModelFactory {
                    initializer {
                        SettingsViewModel(
                            vehicleRepository = vehicleRepository,
                            selectionStore = selectionStore,
                            backupController = backupController,
                            backupRestorer = backupRestorer,
                            themeSettingsStore = themeSettingsStore,
                            timelineSettingsStore = timelineSettingsStore,
                        )
                    }
                }
            },
    )
}

/** Import pipelines wired from the app container's repositories. */
@Composable
private fun rememberDefaultImportPipeline(): ImportPipeline {
    val appContext = LocalContext.current.applicationContext
    val container = appContainer()
    // Configuration-aware: a locale change recomposes and rebuilds the pipeline
    // with the new language (plain context.getString would return stale text).
    // The placeholder survives formatting so the importer can fill in the set name.
    val tireSwapTitle = stringResource(R.string.tire_service_title, "%s")
    val importedVehicleName = stringResource(R.string.import_created_vehicle_name)
    return remember(appContext, container, tireSwapTitle, importedVehicleName) {
        ImportPipeline(
            legacyImporter =
                LegacyImporter(
                    operationRepository = container.operationRepository,
                    partRepository = container.partRepository,
                    tireSetRepository = container.tireSetRepository,
                ),
            myCarImporter =
                MyCarImporter(
                    repositories =
                        MyCarImportRepositories(
                            vehicleRepository = container.vehicleRepository,
                            odometerRepository = container.odometerRepository,
                            operationRepository = container.operationRepository,
                            partRepository = container.partRepository,
                            tireSetRepository = container.tireSetRepository,
                            insuranceRepository = container.insuranceRepository,
                            plannedMaintenanceRepository = container.plannedMaintenanceRepository,
                        ),
                    tireSwapTitle = { tireSwapTitle },
                ),
            vehicleRepository = container.vehicleRepository,
            importedVehicleName = { importedVehicleName },
            onImported = {
                if (WorkManager.isInitialized()) {
                    ReminderScheduler.scheduleCheckNow(appContext)
                }
            },
        )
    }
}
