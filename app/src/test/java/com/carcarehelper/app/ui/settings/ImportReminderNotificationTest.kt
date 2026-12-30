package com.carcarehelper.app.ui.settings

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.room.Room
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.carcarehelper.app.AppContainer
import com.carcarehelper.app.backup.BackupController
import com.carcarehelper.app.backup.BackupDataSources
import com.carcarehelper.app.backup.BackupManager
import com.carcarehelper.app.backup.BackupManagerDeps
import com.carcarehelper.app.backup.BackupRestorer
import com.carcarehelper.app.backup.FakeDocumentsWriter
import com.carcarehelper.app.backup.RestoreException
import com.carcarehelper.app.backup.RestorePlan
import com.carcarehelper.app.backup.RestoreValidation
import com.carcarehelper.app.backup.SharedPrefsBackupSettingsStore
import com.carcarehelper.app.backup.StagedRestore
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.RoomDatabaseBackup
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.importing.LegacyImporter
import com.carcarehelper.app.data.importing.MyCarImportRepositories
import com.carcarehelper.app.data.importing.MyCarImporter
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
import com.carcarehelper.app.notifications.NoReminderDecisions
import com.carcarehelper.app.notifications.ReminderCheckWorker
import com.carcarehelper.app.notifications.ReminderNotifier
import com.carcarehelper.app.notifications.ReminderScheduler
import com.carcarehelper.app.notifications.ReminderWorkerDeps
import com.carcarehelper.app.notifications.SharedPrefsShownReminderStore
import com.carcarehelper.app.settings.FakeTimelineSettingsStore
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.settings.SharedPrefsThemeSettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.time.LocalDate

/**
 * End-to-end Robolectric verification that both import and backup restore
 * trigger [ReminderScheduler.scheduleCheckNow] so overdue insurances (and
 * other imported reminder-bearing data) post notifications immediately rather
 * than waiting for the 12-hour periodic tick.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ImportReminderNotificationTest {
    private val scheduler = TestCoroutineScheduler()
    private val testDispatcher = StandardTestDispatcher(scheduler)
    private val appContext = RuntimeEnvironment.getApplication()

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var database: CarCareDatabase
    private lateinit var notificationManager: NotificationManager
    private lateinit var restorer: RecordingBackupRestorer
    private lateinit var viewModel: SettingsViewModel
    private val restoreEvents = mutableListOf<RestoreUiEvent>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        appContext.getSharedPreferences(BACKUP_PREFS, Context.MODE_PRIVATE).edit { clear() }
        appContext.getSharedPreferences(SHOWN_PREFS, Context.MODE_PRIVATE).edit { clear() }
        shadowOf(appContext).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notificationManager = appContext.getSystemService(NotificationManager::class.java)
        notificationManager.cancelAll()

        database =
            Room
                .inMemoryDatabaseBuilder(appContext, CarCareDatabase::class.java)
                .allowMainThreadQueries()
                .build()

        initTestWorkManager()

        restorer = RecordingBackupRestorer(createStagedRestore())
        viewModel = createViewModel()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        database.close()
    }

    @Test
    fun myCarImport_withOverdueInsurance_triggersImmediateCheckAndPostsNotification() =
        runTest(testDispatcher) {
            val overdueJson =
                """
                {"CarsData":[{"car":{"mark":"Volgoda","model":"Sigma",
                "osago":"Финт Страхование с 01.01.2024 по 01.01.2025"},
                "events":[]}],"Stock":[],"Notes":[]}
                """.trimIndent()

            viewModel.importFile(
                stream = ByteArrayInputStream(overdueJson.toByteArray(Charsets.UTF_8)),
                chosen = ImportFormat.MY_CAR_JSON,
                pipeline = createPipeline(),
            )

            awaitUntil { viewModel.importState.value.result != null }
            awaitCheckNowSucceeded()

            val notifications = shadowOf(notificationManager).allNotifications
            assertEquals(1, notifications.size)
            val notification = notifications.single()
            assertEquals("Volgoda Sigma · OSAGO", titleOf(notification))
            assertTrue("expected expired text, got '${textOf(notification)}'", textOf(notification).contains("Expired"))
        }

    @Test
    fun legacyCsvImport_withData_enqueuesImmediateReminderCheck() =
        runTest(testDispatcher) {
            val stream =
                javaClass.classLoader?.getResourceAsStream("import/legacy-anonymized.csv")
                    ?: error("fixture import/legacy-anonymized.csv not on the test classpath")

            viewModel.importFile(
                stream = stream,
                chosen = ImportFormat.CSV,
                pipeline = createPipeline(),
            )

            awaitUntil { viewModel.importState.value.result != null }
            awaitCheckNowSucceeded()

            val checks =
                WorkManager
                    .getInstance(appContext)
                    .getWorkInfosForUniqueWork(ReminderScheduler.CHECK_NOW_WORK_NAME)
                    .get()
            assertTrue(checks.any { it.state == WorkInfo.State.SUCCEEDED })
        }

    @Test
    fun restoreSuccess_marksPendingCheck_andRestartHookSchedulesNotificationForOverdueInsurance() =
        runTest(testDispatcher) {
            collectRestoreEvents()
            seedRestoredOverdueInsurance()

            viewModel.startRestore(BACKUP_URI)
            awaitUntil { viewModel.backupState.value.restore.pending != null }

            viewModel.decideRestore(confirm = true)
            awaitUntil { restoreEvents.contains(RestoreUiEvent.Restored) }

            // Simulate the fresh process starting after Runtime.getRuntime().exit(0).
            val container = AppContainer(appContext)
            assertTrue(container.schedulePendingReminderCheckIfNeeded())
            assertFalse("pending flag must be consumed once", container.schedulePendingReminderCheckIfNeeded())
            awaitCheckNowSucceeded()

            val notifications = shadowOf(notificationManager).allNotifications
            assertEquals(1, notifications.size)
            assertEquals("Restored Car · OSAGO", titleOf(notifications.single()))
            assertTrue(textOf(notifications.single()).contains("Expired"))
        }

    @Test
    fun restoreFailureAndCancel_doNotScheduleReminderCheckOnRestart() =
        runTest(testDispatcher) {
            collectRestoreEvents()

            viewModel.startRestore(BACKUP_URI)
            awaitUntil { viewModel.backupState.value.restore.pending != null }
            viewModel.decideRestore(confirm = false)
            scheduler.advanceUntilIdle()
            assertFalse(AppContainer(appContext).schedulePendingReminderCheckIfNeeded())

            restorer.performError = RestoreException("disk full")
            viewModel.startRestore(BACKUP_URI)
            awaitUntil { viewModel.backupState.value.restore.pending != null }
            viewModel.decideRestore(confirm = true)
            awaitUntil { restoreEvents.any { it is RestoreUiEvent.Failed } }

            assertFalse(AppContainer(appContext).schedulePendingReminderCheckIfNeeded())
            assertTrue(
                WorkManager
                    .getInstance(appContext)
                    .getWorkInfosForUniqueWork(ReminderScheduler.CHECK_NOW_WORK_NAME)
                    .get()
                    .isEmpty(),
            )
        }

    private fun initTestWorkManager() {
        val deps =
            ReminderWorkerDeps(
                vehicleRepository = VehicleRepository(database.vehicleDao()),
                partRepository = PartRepository(database.partDao()),
                insuranceRepository = InsuranceRepository(database.insuranceDao()),
                odometerRepository = OdometerRepository(database.odometerDao()),
                oilRepository = OilRepository(database.oilCheckDao, database.oilReminderDao),
                plannedMaintenanceRepository =
                    PlannedMaintenanceRepository(database.plannedMaintenanceDao()),
                todoItemRepository = TodoItemRepository(database.todoItemDao),
                shownStore = SharedPrefsShownReminderStore(appContext),
                decisionStore = NoReminderDecisions,
                notifier = ReminderNotifier,
            )
        val factory =
            object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters,
                ): ListenableWorker = TestReminderCheckWorker(appContext, workerParameters, deps)
            }
        val config =
            Configuration
                .Builder()
                .setMinimumLoggingLevel(Log.DEBUG)
                .setExecutor(SynchronousExecutor())
                .setWorkerFactory(factory)
                .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(appContext, config)
    }

    private fun createPipeline(): ImportPipeline =
        ImportPipeline(
            legacyImporter =
                LegacyImporter(
                    operationRepository = OperationRepository(database.operationDao()),
                    partRepository = PartRepository(database.partDao()),
                    tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao()),
                ),
            myCarImporter =
                MyCarImporter(
                    repositories =
                        MyCarImportRepositories(
                            vehicleRepository = VehicleRepository(database.vehicleDao()),
                            odometerRepository = OdometerRepository(database.odometerDao()),
                            operationRepository = OperationRepository(database.operationDao()),
                            partRepository = PartRepository(database.partDao()),
                            tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao()),
                            insuranceRepository = InsuranceRepository(database.insuranceDao()),
                            plannedMaintenanceRepository =
                                PlannedMaintenanceRepository(database.plannedMaintenanceDao()),
                        ),
                ),
            vehicleRepository = VehicleRepository(database.vehicleDao()),
            importedVehicleName = { "Imported car" },
            onImported = { ReminderScheduler.scheduleCheckNow(appContext) },
        )

    private fun createViewModel(): SettingsViewModel {
        val store = SharedPrefsBackupSettingsStore(appContext)
        val manager =
            BackupManager(
                appContext,
                BackupManagerDeps(
                    dataSources =
                        BackupDataSources(
                            vehicles = VehicleRepository(database.vehicleDao()),
                            operations = OperationRepository(database.operationDao()),
                            odometer = OdometerRepository(database.odometerDao()),
                            parts = PartRepository(database.partDao()),
                            tireSets = TireSetRepository(database.tireSetDao(), database.tireSetEventDao()),
                            insurances = InsuranceRepository(database.insuranceDao()),
                            plannedMaintenance = PlannedMaintenanceRepository(database.plannedMaintenanceDao()),
                            servicePresets = ServicePresetRepository(database.servicePresetDao()),
                            attachments = AttachmentRepository(database.attachmentDao()),
                            oil = OilRepository(database.oilCheckDao, database.oilReminderDao),
                        ),
                    settingsStore = store,
                    databaseBackup = RoomDatabaseBackup { database },
                    documentsWriterFactory = { FakeDocumentsWriter() },
                ),
            )
        return SettingsViewModel(
            vehicleRepository = VehicleRepository(database.vehicleDao()),
            selectionStore = FakeVehicleSelectionStore(),
            backupController = BackupController(store, manager),
            backupRestorer = restorer,
            themeSettingsStore = SharedPrefsThemeSettingsStore(appContext),
            timelineSettingsStore = FakeTimelineSettingsStore(),
        )
    }

    private fun seedRestoredOverdueInsurance() {
        runBlocking {
            val vehicleId =
                database.vehicleDao().upsert(
                    VehicleEntity(
                        name = "Restored Car",
                        make = "Toyota",
                        model = "Corolla",
                        createdAtEpochDay = LocalDate.now().toEpochDay() - 400,
                    ),
                )
            database.insuranceDao().upsert(
                InsuranceEntity(
                    vehicleId = vehicleId,
                    typeName = "OSAGO",
                    endEpochDay = LocalDate.now().toEpochDay() - 10,
                ),
            )
        }
    }

    private fun TestScope.collectRestoreEvents() {
        backgroundScope.launch(UnconfinedTestDispatcher(scheduler)) {
            viewModel.restoreEvents.collect { restoreEvents += it }
        }
        scheduler.advanceUntilIdle()
    }

    private fun awaitCheckNowSucceeded() {
        awaitUntil {
            val infos =
                WorkManager
                    .getInstance(appContext)
                    .getWorkInfosForUniqueWork(ReminderScheduler.CHECK_NOW_WORK_NAME)
                    .get()
            infos.any { it.state == WorkInfo.State.SUCCEEDED }
        }
    }

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MILLIS
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out waiting for import/restore reminder check" }
            scheduler.advanceUntilIdle()
            if (condition()) break
            Thread.sleep(SLEEP_MILLIS)
        }
    }

    private fun createStagedRestore(): StagedRestore {
        val root = temp.newFolder("staged-restore")
        val dbFile = File(root, "carcare.db").apply { writeText("STAGED") }
        val plan =
            RestorePlan(
                createdAtEpochMillis = 1_763_000_000_000L,
                csvRowCounts = mapOf("vehicles.csv" to 1),
                attachmentCount = 0,
            )
        return StagedRestore(root, dbFile, attachments = null, plan = plan)
    }

    private class TestReminderCheckWorker(
        context: Context,
        workerParameters: WorkerParameters,
        private val workerDeps: ReminderWorkerDeps,
    ) : ReminderCheckWorker(context, workerParameters) {
        override fun createDeps(): ReminderWorkerDeps = workerDeps
    }

    private class RecordingBackupRestorer(
        private val staged: StagedRestore,
    ) : BackupRestorer {
        var performError: Exception? = null

        override fun openBackup(uri: String): InputStream = ByteArrayInputStream(ByteArray(1))

        override fun validate(zip: InputStream): RestoreValidation = RestoreValidation.Valid(staged.plan)

        override fun stage(uri: String): StagedRestore = staged

        override fun performRestore(staged: StagedRestore) {
            performError?.let { throw it }
        }
    }

    private fun titleOf(notification: Notification): String =
        notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString()

    private fun textOf(notification: Notification): String =
        notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    private companion object {
        const val BACKUP_URI = "content://test/backup.zip"
        const val BACKUP_PREFS = "backup_settings"
        const val SHOWN_PREFS = "notifications_shown_reminders"
        const val TIMEOUT_MILLIS = 5_000L
        const val SLEEP_MILLIS = 20L
    }
}
