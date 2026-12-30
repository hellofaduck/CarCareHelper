package com.carcarehelper.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.room.Room
import androidx.work.WorkManager
import com.carcarehelper.app.backup.BackupController
import com.carcarehelper.app.backup.BackupDataSources
import com.carcarehelper.app.backup.BackupManager
import com.carcarehelper.app.backup.BackupManagerDeps
import com.carcarehelper.app.backup.BackupRestorer
import com.carcarehelper.app.backup.BackupSettingsStore
import com.carcarehelper.app.backup.SafDocumentsWriter
import com.carcarehelper.app.backup.SharedPrefsBackupSettingsStore
import com.carcarehelper.app.backup.ZipBackupRestorer
import com.carcarehelper.app.core.backup.BackupPolicy
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.RoomDatabaseBackup
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.TodoItemRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.notifications.ReminderCoordinator
import com.carcarehelper.app.notifications.ReminderCoordinatorDeps
import com.carcarehelper.app.notifications.ReminderScheduler
import com.carcarehelper.app.settings.AppCompatLocaleApplier
import com.carcarehelper.app.settings.CurrencySettingsStore
import com.carcarehelper.app.settings.LocaleApplier
import com.carcarehelper.app.settings.OilProposalDismissalStore
import com.carcarehelper.app.settings.SharedPrefsCurrencySettingsStore
import com.carcarehelper.app.settings.SharedPrefsOilProposalDismissalStore
import com.carcarehelper.app.settings.SharedPrefsThemeSettingsStore
import com.carcarehelper.app.settings.SharedPrefsTimelineSettingsStore
import com.carcarehelper.app.settings.SharedPrefsVehicleSelectionStore
import com.carcarehelper.app.settings.ThemeSettingsStore
import com.carcarehelper.app.settings.TimelineSettingsStore
import com.carcarehelper.app.settings.VehicleSelectionStore
import com.carcarehelper.app.update.GitHubReleaseClient
import com.carcarehelper.app.update.HttpApkDownloader
import com.carcarehelper.app.update.SharedPrefsUpdateSettingsStore
import com.carcarehelper.app.update.UpdateConfig
import com.carcarehelper.app.update.UpdateController
import com.carcarehelper.app.update.UpdateInstaller
import com.carcarehelper.app.update.UpdateSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.time.Duration

class CarCareApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // WorkManager's default initializer (androidx.startup provider) runs
        // before Application.onCreate on devices. Keep Robolectric unit tests
        // hermetic: its Build.FINGERPRINT is "robolectric" and scheduling
        // would enqueue real work into every test's application.
        if (Build.FINGERPRINT != "robolectric" && WorkManager.isInitialized()) {
            ReminderScheduler.schedulePeriodicChecks(this)
            // A restore that just swapped the database asked for one immediate
            // check against the fresh data (consumed once, survives exit).
            container.schedulePendingReminderCheckIfNeeded()
            // Deliver what became due while the app was closed without
            // waiting for the next periodic tick (up to 12 h away).
            ReminderScheduler.scheduleCheckNow(this)
            // And keep the schedule in step with the data: any save, delete
            // or import re-runs the check through the coordinator.
            container.startReminderCoordinator()
        }
        // Automatic Drive backup (§10a): check on app start, at most once per
        // 24 h and only when a folder is configured. Same Robolectric guard —
        // failures land in the backup settings store, never crash startup.
        if (Build.FINGERPRINT != "robolectric") {
            container.runAutoBackupIfDue()
            // Opt-in self-update check: silent, at most once per 24 h, and only
            // after the user enabled it in Settings (see UpdateConfig — it also
            // no-ops while the release slug is still a placeholder).
            UpdateConfig.launchStartupCheckIfDue(this)
        }
    }
}

/**
 * Manual dependency container — no DI framework on purpose (simple local app).
 * The Room database and repositories are created lazily on first use.
 */
class AppContainer(
    context: Context,
) {
    private val appContext: Context = context.applicationContext

    /** Scope for application-lifetime background work (the on-start auto backup). */
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var databaseDelegate: CarCareDatabase? = null

    // A lazy that can be nulled by [closeDatabase] (restore-only): double-
    // checked locking keeps the first-access safety `by lazy` used to give.
    private val database: CarCareDatabase
        get() =
            databaseDelegate ?: synchronized(this) {
                databaseDelegate ?: buildDatabase().also { databaseDelegate = it }
            }

    private fun buildDatabase(): CarCareDatabase =
        Room
            .databaseBuilder(appContext, CarCareDatabase::class.java, DATABASE_NAME)
            .addMigrations(
                CarCareDatabase.MIGRATION_1_2,
                CarCareDatabase.MIGRATION_2_3,
                CarCareDatabase.MIGRATION_3_4,
                CarCareDatabase.MIGRATION_4_5,
                CarCareDatabase.MIGRATION_5_6,
                CarCareDatabase.MIGRATION_6_7,
                CarCareDatabase.MIGRATION_7_8,
                CarCareDatabase.MIGRATION_8_9,
                CarCareDatabase.MIGRATION_9_10,
                CarCareDatabase.MIGRATION_10_11,
            ).build()

    val vehicleRepository: VehicleRepository by lazy { VehicleRepository(database.vehicleDao()) }

    val odometerRepository: OdometerRepository by lazy { OdometerRepository(database.odometerDao()) }

    val operationRepository: OperationRepository by lazy { OperationRepository(database.operationDao()) }

    val partRepository: PartRepository by lazy { PartRepository(database.partDao()) }

    val tireSetRepository: TireSetRepository by lazy {
        TireSetRepository(database.tireSetDao(), database.tireSetEventDao())
    }

    val insuranceRepository: InsuranceRepository by lazy { InsuranceRepository(database.insuranceDao()) }

    val servicePresetRepository: ServicePresetRepository by lazy {
        ServicePresetRepository(database.servicePresetDao())
    }

    val plannedMaintenanceRepository: PlannedMaintenanceRepository by lazy {
        PlannedMaintenanceRepository(database.plannedMaintenanceDao())
    }

    val todoItemRepository: TodoItemRepository by lazy { TodoItemRepository(database.todoItemDao) }

    val attachmentRepository: AttachmentRepository by lazy { AttachmentRepository(database.attachmentDao()) }

    val oilRepository: OilRepository by lazy { OilRepository(database.oilCheckDao, database.oilReminderDao) }

    val backupSettingsStore: BackupSettingsStore by lazy { SharedPrefsBackupSettingsStore(appContext) }

    /** App theme preference (System / Light / Dark); collected by MainActivity. */
    val themeSettingsStore: ThemeSettingsStore by lazy { SharedPrefsThemeSettingsStore(appContext) }

    /** Id of the vehicle selected in the top switcher; drives every per-vehicle screen. */
    val vehicleSelectionStore: VehicleSelectionStore by lazy { SharedPrefsVehicleSelectionStore(appContext) }

    /** Whether the Timeline shows standalone odometer readings as rows (on by default). */
    val timelineSettingsStore: TimelineSettingsStore by lazy { SharedPrefsTimelineSettingsStore(appContext) }

    /**
     * The currency symbol shown next to stored costs (display-only — amounts
     * are never converted); AppShell collects it into the currency composition
     * local.
     */
    val currencySettingsStore: CurrencySettingsStore by lazy { SharedPrefsCurrencySettingsStore(appContext) }

    /** Dismissed oil-change proposal windows per vehicle. */
    val oilProposalDismissalStore: OilProposalDismissalStore by lazy {
        SharedPrefsOilProposalDismissalStore(appContext)
    }

    /** Self-update prefs: when the last check ran + the release it found. */
    val updateSettingsStore: UpdateSettingsStore by lazy { SharedPrefsUpdateSettingsStore(appContext) }

    /**
     * Applies the per-app language choice (System / Русский / English);
     * appcompat persists it — the container keeps no separate language store.
     */
    val localeApplier: LocaleApplier by lazy { AppCompatLocaleApplier() }

    /** WAL-checkpoint + copy producer for the Room db file (see [RoomDatabaseBackup]). */
    internal val databaseBackup: RoomDatabaseBackup by lazy { RoomDatabaseBackup { database } }

    /**
     * Observes every reminder-relevant flow and re-schedules the reminder
     * check on any change — the interactive half of the reminder schedule
     * (the ~12 h periodic check is the time-passing half). Started once from
     * [CarCareApp.onCreate]; see [ReminderCoordinator].
     */
    internal val reminderCoordinator: ReminderCoordinator by lazy {
        ReminderCoordinator(
            deps =
                ReminderCoordinatorDeps(
                    vehicleRepository = vehicleRepository,
                    partRepository = partRepository,
                    insuranceRepository = insuranceRepository,
                    plannedMaintenanceRepository = plannedMaintenanceRepository,
                    odometerRepository = odometerRepository,
                    oilRepository = oilRepository,
                    todoItemRepository = todoItemRepository,
                ),
            scope = applicationScope,
            scheduleCheck = { ReminderScheduler.scheduleDataChangeCheck(appContext) },
            // The to-dos' precision wakes: "remind in advance" must not wait
            // for the ~12 h periodic tick (see ReminderScheduler).
            scheduleTodoWake = { todoId, delayMillis ->
                ReminderScheduler.scheduleTodoLeadCheckAfter(appContext, todoId, Duration.ofMillis(delayMillis))
            },
            cancelTodoWake = { todoId -> ReminderScheduler.cancelTodoLeadCheck(appContext, todoId) },
        )
    }

    /** Starts the reminder coordinator; the app calls this once at startup. */
    fun startReminderCoordinator() {
        reminderCoordinator.start()
    }

    /**
     * TERMINAL, restore-only (see [BackupRestorer]): checkpoints the WAL,
     * closes the Room instance and drops the delegate so the next [database]
     * access builds a fresh one over whatever file is on disk by then. Every
     * repository created before this call keeps DAOs of the CLOSED instance
     * and is dead afterwards — normal app code must never call this. The only
     * caller is the restore flow, which replaces the db file immediately
     * after and then restarts the process.
     */
    fun closeDatabase() {
        val existing = databaseDelegate ?: return
        // Checkpoint while the delegate still points at the live instance.
        runCatching { databaseBackup.checkpoint() }
        databaseDelegate = null
        runCatching { existing.close() }
    }

    /** Staged restore runner bound to this container's cache, db path and close hook. */
    val backupRestorer: BackupRestorer by lazy {
        ZipBackupRestorer(
            stagingRoot = File(appContext.cacheDir, RESTORE_STAGING_DIR),
            openZip = { uri ->
                runCatching { appContext.contentResolver.openInputStream(Uri.parse(uri)) }.getOrNull()
            },
            liveDatabaseFile = { appContext.getDatabasePath(DATABASE_NAME) },
            liveFilesDir = { appContext.filesDir },
            checkpointAndClose = ::closeDatabase,
        )
    }

    fun backupManager(): BackupManager =
        BackupManager(
            appContext,
            BackupManagerDeps(
                dataSources =
                    BackupDataSources(
                        vehicles = vehicleRepository,
                        operations = operationRepository,
                        odometer = odometerRepository,
                        parts = partRepository,
                        tireSets = tireSetRepository,
                        insurances = insuranceRepository,
                        plannedMaintenance = plannedMaintenanceRepository,
                        servicePresets = servicePresetRepository,
                        attachments = attachmentRepository,
                        oil = oilRepository,
                    ),
                settingsStore = backupSettingsStore,
                databaseBackup = databaseBackup,
                documentsWriterFactory = { treeUri -> SafDocumentsWriter(appContext, Uri.parse(treeUri)) },
            ),
        )

    fun backupController(): BackupController = BackupController(backupSettingsStore, backupManager())

    /**
     * App-lifetime self-update driver: drives the manual check and (only when
     * the user opted in) the silent startup check. Memoized so download/install
     * state survives navigation — unlike [backupController], stateful, hence
     * the private lazy delegate.
     */
    fun updateController(): UpdateController = updateControllerDelegate

    private val updateControllerDelegate: UpdateController by lazy {
        UpdateController(
            client = GitHubReleaseClient(UpdateConfig.releasesEndpoint),
            downloader = HttpApkDownloader(File(appContext.cacheDir, UPDATE_CACHE_DIR)),
            installer =
                UpdateInstaller(appContext) { intent ->
                    // App-context starts need the new-task flag; the installer
                    // never runs silently, the system installer confirms.
                    appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                },
            store = updateSettingsStore,
            scope = applicationScope,
            installedVersionCode = {
                val packageInfo = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    packageInfo.longVersionCode
                } else {
                    packageInfo.versionCode.toLong()
                }
            },
        )
    }

    /**
     * If a backup restore just replaced the database before the process exit,
     * consumes the persisted flag and enqueues an immediate reminder check on
     * the freshly opened database so overdue insurances and parts notify promptly.
     */
    fun schedulePendingReminderCheckIfNeeded(
        scheduleCheckNow: () -> Unit = { ReminderScheduler.scheduleCheckNow(appContext) },
    ): Boolean {
        if (!backupSettingsStore.consumeReminderCheckPending()) return false
        scheduleCheckNow()
        return true
    }

    /**
     * Starts the on-start auto backup when a folder is configured and the last
     * backup is older than the policy interval (24 h). Errors are swallowed by
     * [BackupManager] into the settings store, so this can never crash startup.
     */
    fun runAutoBackupIfDue() {
        val settings = backupSettingsStore
        if (settings.treeUri() == null) return
        if (!BackupPolicy.isAutoBackupDue(settings.lastBackupEpochMillis(), System.currentTimeMillis())) return
        applicationScope.launch { backupManager().runBackup() }
    }

    private companion object {
        const val DATABASE_NAME = "carcare.db"
        const val RESTORE_STAGING_DIR = "restore-staging"

        /** Where release APKs download (FileProvider-scoped to cache/updates/). */
        const val UPDATE_CACHE_DIR = "updates"
    }
}
