package com.carcarehelper.app.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carcarehelper.app.backup.BackupController
import com.carcarehelper.app.backup.BackupRestorer
import com.carcarehelper.app.backup.BackupResult
import com.carcarehelper.app.backup.RestoreValidation
import com.carcarehelper.app.backup.StagedRestore
import com.carcarehelper.app.data.importing.LegacyImportSummary
import com.carcarehelper.app.data.importing.MyCarImportSummary
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.ThemeSetting
import com.carcarehelper.app.settings.ThemeSettingsStore
import com.carcarehelper.app.settings.TimelineSettingsStore
import com.carcarehelper.app.settings.VehicleSelectionStore
import com.carcarehelper.app.settings.resolveSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * State of the restore-from-backup flow: validating the picked zip, the staged
 * payload awaiting confirmation (non-null [pending] shows the dialog) and the
 * final swap.
 */
data class RestoreUiState(
    val validating: Boolean = false,
    val restoring: Boolean = false,
    val pending: StagedRestore? = null,
) {
    val working: Boolean get() = validating || restoring
}

/**
 * State of the backup card; [treeUri] is kept so the screen can release the
 * grant. [restore] carries the restore-from-backup flow that lives on the
 * same card.
 */
data class BackupUiState(
    val treeUri: String? = null,
    val lastBackupEpochMillis: Long? = null,
    val running: Boolean = false,
    val restore: RestoreUiState = RestoreUiState(),
)

/** The two import sources the user picks between in the Data card. */
enum class ImportFormat {
    CSV,
    MY_CAR_JSON,
}

/**
 * Outcome of one import run: the summary of whichever pipeline ran, plus
 * [rerouted] — true when the file was sniffed as the OTHER format than the
 * user chose and was imported accordingly (the dialog explains the swap).
 */
sealed interface ImportResult {
    data class Csv(
        val summary: LegacyImportSummary,
        val rerouted: Boolean = false,
    ) : ImportResult

    data class MyCarJson(
        val summary: MyCarImportSummary,
        val rerouted: Boolean = false,
    ) : ImportResult
}

/** State of the Data card; a non-null [result] shows the dialog. */
data class ImportUiState(
    val running: Boolean = false,
    val result: ImportResult? = null,
)

/** One-shot outcomes of backup actions; the screen shows them as snackbars. */
sealed interface BackupUiEvent {
    data object FolderSaved : BackupUiEvent

    data object Disabled : BackupUiEvent

    data class Succeeded(
        val fileName: String,
    ) : BackupUiEvent

    data object NoFolder : BackupUiEvent

    data class Failed(
        val message: String,
    ) : BackupUiEvent
}

/** One-shot import failure (unreadable stream or crashed inserts). */
sealed interface ImportUiEvent {
    data object Failed : ImportUiEvent
}

/**
 * One-shot restore outcomes: [Restored] makes the screen toast and restart the
 * process (every Room holder must die with the replaced database).
 */
sealed interface RestoreUiEvent {
    data object Restored : RestoreUiEvent

    /** The picked file failed validation — nothing was staged or mutated. */
    data object Invalid : RestoreUiEvent

    data class Failed(
        val message: String,
    ) : RestoreUiEvent
}

/** UI state of the Settings tab; [vehicleId] is the import target, if any. */
data class SettingsUiState(
    val initialLoading: Boolean = true,
    val vehicleId: Long? = null,
)

/**
 * App-scoped half of the former VehicleViewModel: theme, backup and legacy
 * import — nothing machine-specific. The import target follows the vehicle
 * selected in the top switcher (falls back to the first vehicle).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel(
    private val vehicleRepository: VehicleRepository,
    private val selectionStore: VehicleSelectionStore,
    private val backupController: BackupController,
    private val backupRestorer: BackupRestorer,
    private val themeSettingsStore: ThemeSettingsStore,
    private val timelineSettingsStore: TimelineSettingsStore,
) : ViewModel() {
    /** One-shot backup outcomes; the screen shows them as snackbars. */
    val backupEvents = MutableSharedFlow<BackupUiEvent>(extraBufferCapacity = 1)

    /** One-shot import failures; the screen shows them as snackbars. */
    val importEvents = MutableSharedFlow<ImportUiEvent>(extraBufferCapacity = 1)

    /** One-shot restore outcomes; the screen toasts + restarts on [RestoreUiEvent.Restored]. */
    val restoreEvents = MutableSharedFlow<RestoreUiEvent>(extraBufferCapacity = 1)

    /**
     * App theme preference; the Appearance card renders it and MainActivity
     * collects the same store, so a selection flips the theme live.
     */
    val themeSetting: StateFlow<ThemeSetting> = themeSettingsStore.setting

    /**
     * Whether the Timeline shows standalone odometer readings as their own
     * rows; the Timeline collects the same store, so a flip applies live.
     */
    val showOdometerChanges: StateFlow<Boolean> = timelineSettingsStore.showOdometerChanges

    /**
     * Whether the Timeline shows the year / work-type filter dropdowns under
     * the hero; the Timeline collects the same store, so a flip applies live.
     */
    val showTimelineFilters: StateFlow<Boolean> = timelineSettingsStore.showTimelineFilters

    private val backupStateFlow = MutableStateFlow(BackupUiState())

    val backupState: StateFlow<BackupUiState> = backupStateFlow.asStateFlow()

    private val importStateFlow = MutableStateFlow(ImportUiState())

    val importState: StateFlow<ImportUiState> = importStateFlow.asStateFlow()

    init {
        refreshBackupState()
    }

    val uiState: StateFlow<SettingsUiState> =
        combine(
            vehicleRepository.observeAll(),
            selectionStore.selection,
        ) { vehicles, selectedId -> resolveSelection(selectedId, vehicles) }
            .map { vehicle ->
                SettingsUiState(initialLoading = false, vehicleId = vehicle?.id)
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = SettingsUiState(),
            )

    /** Persists the picked app theme; applied immediately by MainActivity. */
    fun setThemeSetting(setting: ThemeSetting) {
        themeSettingsStore.set(setting)
    }

    /** Persists a timeline preference; only the passed ones change. */
    fun updateTimelineSettings(
        showOdometerChanges: Boolean? = null,
        showTimelineFilters: Boolean? = null,
    ) {
        showOdometerChanges?.let { timelineSettingsStore.setShowOdometerChanges(it) }
        showTimelineFilters?.let { timelineSettingsStore.setShowTimelineFilters(it) }
    }

    /** Saves the freshly picked backup folder (the grant itself is persisted by the screen). */
    fun chooseBackupFolder(uri: Uri) {
        backupController.settingsStore.setTreeUri(uri.toString())
        refreshBackupState()
        backupEvents.tryEmit(BackupUiEvent.FolderSaved)
    }

    /** Clears the backup folder; the screen releases the persisted grant. */
    fun disableBackup() {
        backupController.settingsStore.setTreeUri(null)
        refreshBackupState()
        backupEvents.tryEmit(BackupUiEvent.Disabled)
    }

    /** Runs a backup now (manual action from the card); emits the outcome once. */
    fun backupNow() {
        if (backupStateFlow.value.running) return
        backupStateFlow.update { it.copy(running = true) }
        viewModelScope.launch {
            val event =
                when (val result = backupController.manager.runBackup()) {
                    is BackupResult.Success -> BackupUiEvent.Succeeded(result.fileName)
                    BackupResult.NoFolderConfigured -> BackupUiEvent.NoFolder
                    is BackupResult.Error -> BackupUiEvent.Failed(result.message)
                }
            refreshBackupState()
            backupStateFlow.update { it.copy(running = false) }
            backupEvents.tryEmit(event)
        }
    }

    /**
     * Imports the picked file with the pipeline the user chose in the Data
     * card. The chosen format is authoritative, but a first-character sniff
     * acts as a safety net: a file that clearly starts with `{` runs through
     * the MyCar JSON importer (and vice versa), and the result dialog then
     * tells the user the file was imported as the other format. CSV data
     * lands in the selected car; with an empty garage the import creates one
     * for it. A null [stream] (the picked file could not be opened) is reported through
     * [importEvents]. The stream is closed here — the screen hands it over
     * and forgets about it.
     */
    fun importFile(
        stream: InputStream?,
        chosen: ImportFormat,
        pipeline: ImportPipeline,
    ) {
        if (stream == null || importStateFlow.value.running) {
            stream?.close()
            importEvents.tryEmit(ImportUiEvent.Failed)
            return
        }
        importStateFlow.update { it.copy(running = true) }
        viewModelScope.launch {
            // Read the garage directly: the WhileSubscribed UI state is only
            // populated while the screen is being collected.
            val vehicleId =
                resolveSelection(
                    selectionStore.selection.value,
                    vehicleRepository.observeAll().first(),
                )?.id
            val outcome = withContext(Dispatchers.IO) { runImport(stream, chosen, pipeline, vehicleId) }
            when (outcome) {
                is ImportOutcome.Done ->
                    importStateFlow.update { it.copy(running = false, result = outcome.result) }
                ImportOutcome.Failed -> {
                    importEvents.tryEmit(ImportUiEvent.Failed)
                    importStateFlow.update { it.copy(running = false) }
                }
            }
        }
    }

    /** Closes the import result dialog. */
    fun dismissImportResult() {
        importStateFlow.update { it.copy(result = null) }
    }

    /**
     * Starts restoring the picked backup zip: validate it read-only, stage db +
     * attachments into the cache (nothing live is touched yet) and open the
     * confirm dialog. Failures surface as one-shot [RestoreUiEvent]s and the
     * restore state returns to idle — no partial mutation ever happened.
     */
    fun startRestore(uri: String?) {
        if (uri == null || backupStateFlow.value.restore.working) return
        backupStateFlow.update { it.copy(restore = RestoreUiState(validating = true)) }
        viewModelScope.launch {
            val staged =
                withContext(Dispatchers.IO) {
                    val stream = runCatching { backupRestorer.openBackup(uri) }.getOrNull()
                    if (stream == null) {
                        restoreEvents.tryEmit(RestoreUiEvent.Invalid)
                        null
                    } else {
                        stream.use { input ->
                            when (backupRestorer.validate(input)) {
                                is RestoreValidation.Invalid -> {
                                    restoreEvents.tryEmit(RestoreUiEvent.Invalid)
                                    null
                                }
                                is RestoreValidation.Valid ->
                                    runCatching { backupRestorer.stage(uri) }.getOrElse { failure ->
                                        restoreEvents.tryEmit(
                                            RestoreUiEvent.Failed(failure.message ?: failure.javaClass.simpleName),
                                        )
                                        null
                                    }
                            }
                        }
                    }
                }
            backupStateFlow.update { current ->
                current.copy(
                    restore = if (staged == null) RestoreUiState() else RestoreUiState(pending = staged),
                )
            }
        }
    }

    /**
     * The restore confirmation's answer. With [confirm] the staged swap runs
     * (checkpoint + close the live database, copy attachments, replace the db
     * file) — on success only [RestoreUiEvent.Restored] is emitted, the state
     * stays "restoring" because the process is about to be restarted anyway;
     * without it the staged files are discarded.
     */
    fun decideRestore(confirm: Boolean) {
        val restore = backupStateFlow.value.restore
        val staged = restore.pending
        if (staged != null && !restore.restoring) {
            if (confirm) {
                backupStateFlow.update { it.copy(restore = RestoreUiState(restoring = true)) }
                viewModelScope.launch {
                    val failure =
                        withContext(Dispatchers.IO) {
                            val error = runCatching { backupRestorer.performRestore(staged) }.exceptionOrNull()
                            if (error == null) {
                                // Persist synchronously on IO before RestoreUiEvent.Restored exits the
                                // process; the restarted CarCareApp consumes this flag and enqueues
                                // ReminderScheduler.scheduleCheckNow against the fresh restored database.
                                runCatching { backupController.settingsStore.markReminderCheckPending() }
                            }
                            error
                        }
                    if (failure == null) {
                        restoreEvents.tryEmit(RestoreUiEvent.Restored)
                    } else {
                        restoreEvents.tryEmit(RestoreUiEvent.Failed(failure.message ?: failure.javaClass.simpleName))
                        backupStateFlow.update { it.copy(restore = RestoreUiState()) }
                    }
                }
            } else {
                staged.cleanup()
                backupStateFlow.update { it.copy(restore = RestoreUiState()) }
            }
        }
    }

    private fun refreshBackupState() {
        val settings = backupController.settingsStore
        backupStateFlow.update {
            it.copy(
                treeUri = settings.treeUri(),
                lastBackupEpochMillis = settings.lastBackupEpochMillis(),
            )
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

/**
 * Reads the whole (small) export, sniffs its format and runs one pipeline.
 * File-level because it needs nothing from the ViewModel instance beyond the
 * import target id, which is passed in.
 */
private suspend fun runImport(
    stream: InputStream,
    chosen: ImportFormat,
    pipeline: ImportPipeline,
    vehicleId: Long?,
): ImportOutcome {
    val bytes = runCatching { stream.use { it.readBytes() } }.getOrNull() ?: return ImportOutcome.Failed
    return if (looksLikeJson(bytes)) {
        runMyCarImport(bytes, pipeline, rerouted = chosen != ImportFormat.MY_CAR_JSON)
    } else {
        runLegacyCsvImport(bytes, pipeline, vehicleId, rerouted = chosen != ImportFormat.CSV)
    }
}

private suspend fun runMyCarImport(
    bytes: ByteArray,
    pipeline: ImportPipeline,
    rerouted: Boolean,
): ImportOutcome {
    val summary = pipeline.importMyCarJson(bytes)
    return if (summary == null) {
        ImportOutcome.Failed
    } else {
        ImportOutcome.Done(ImportResult.MyCarJson(summary, rerouted))
    }
}

private suspend fun runLegacyCsvImport(
    bytes: ByteArray,
    pipeline: ImportPipeline,
    vehicleId: Long?,
    rerouted: Boolean,
): ImportOutcome {
    val summary = pipeline.importLegacyCsv(bytes, vehicleId)
    return if (summary == null) {
        ImportOutcome.Failed
    } else {
        ImportOutcome.Done(ImportResult.Csv(summary, rerouted))
    }
}

/** First non-whitespace character `{` (after an optional BOM) → JSON. */
private fun looksLikeJson(bytes: ByteArray): Boolean =
    bytes
        .toString(Charsets.UTF_8)
        .removePrefix(JSON_SNIFF_BOM)
        .trimStart()
        .startsWith("{")

private const val JSON_SNIFF_BOM = "\uFEFF"

/** Internal result of one import run, before it lands in [ImportUiState]. */
private sealed interface ImportOutcome {
    data class Done(
        val result: ImportResult,
    ) : ImportOutcome

    data object Failed : ImportOutcome
}
