package com.carcarehelper.app.ui.settings

import androidx.room.Room
import com.carcarehelper.app.backup.BackupController
import com.carcarehelper.app.backup.BackupDataSources
import com.carcarehelper.app.backup.BackupManager
import com.carcarehelper.app.backup.BackupManagerDeps
import com.carcarehelper.app.backup.BackupRestorer
import com.carcarehelper.app.backup.FakeDocumentsWriter
import com.carcarehelper.app.backup.RestoreException
import com.carcarehelper.app.backup.RestoreInvalidReason
import com.carcarehelper.app.backup.RestorePlan
import com.carcarehelper.app.backup.RestoreValidation
import com.carcarehelper.app.backup.SharedPrefsBackupSettingsStore
import com.carcarehelper.app.backup.StagedRestore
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
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeTimelineSettingsStore
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.settings.SharedPrefsThemeSettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * State-machine tests of the restore flow in [SettingsViewModel] with a fake
 * [BackupRestorer] that records every call: validate → stage → confirm dialog
 * → performRestore, plus the invalid/failed/cancelled paths. The restore work
 * hops to Dispatchers.IO, so each step is awaited with a deadline-bounded
 * advanceUntilIdle loop instead of pure virtual time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsViewModelRestoreTest {
    private val scheduler = TestCoroutineScheduler()
    private val testDispatcher = StandardTestDispatcher(scheduler)
    private val appContext = RuntimeEnvironment.getApplication()

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var database: CarCareDatabase
    private lateinit var viewModel: SettingsViewModel
    private lateinit var restorer: FakeBackupRestorer
    private lateinit var staged: StagedRestore
    private val events = mutableListOf<RestoreUiEvent>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        database =
            Room
                .inMemoryDatabaseBuilder(appContext, CarCareDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        staged = stagedRestore()
        restorer = FakeBackupRestorer(staged)
        viewModel = createViewModel()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        database.close()
    }

    @Test
    fun startRestore_validBackup_opensConfirmDialog() =
        runTest(testDispatcher) {
            collectEvents()

            viewModel.startRestore(BACKUP_URI)
            awaitUntil { viewModel.backupState.value.restore.pending != null }

            assertEquals(listOf(BACKUP_URI), restorer.openedUris)
            assertEquals(listOf(BACKUP_URI), restorer.stagedUris)
            assertEquals(staged, viewModel.backupState.value.restore.pending)
            assertFalse(viewModel.backupState.value.restore.working)
        }

    @Test
    fun startRestore_invalidBackup_emitsInvalidEvent_andStagesNothing() =
        runTest(testDispatcher) {
            collectEvents()
            restorer.validation = RestoreValidation.Invalid(RestoreInvalidReason.NOT_A_ZIP)

            viewModel.startRestore(BACKUP_URI)
            awaitUntil { events.contains(RestoreUiEvent.Invalid) }

            assertTrue(restorer.openedUris.isNotEmpty())
            assertTrue(restorer.stagedUris.isEmpty())
            assertNull(viewModel.backupState.value.restore.pending)
        }

    @Test
    fun startRestore_unopenableBackup_emitsInvalidEvent() =
        runTest(testDispatcher) {
            collectEvents()
            restorer.openable = false

            viewModel.startRestore(BACKUP_URI)
            awaitUntil { events.contains(RestoreUiEvent.Invalid) }

            assertTrue(restorer.stagedUris.isEmpty())
        }

    @Test
    fun confirmRestore_performsSwap_andEmitsRestored() =
        runTest(testDispatcher) {
            collectEvents()
            viewModel.startRestore(BACKUP_URI)
            awaitUntil { viewModel.backupState.value.restore.pending != null }

            viewModel.decideRestore(confirm = true)
            awaitUntil { events.contains(RestoreUiEvent.Restored) }

            assertEquals(listOf(staged), restorer.performed)
            assertTrue(viewModel.backupState.value.restore.restoring)
        }

    @Test
    fun confirmRestore_failingSwap_emitsFailedEvent_andClearsPending() =
        runTest(testDispatcher) {
            collectEvents()
            restorer.performError = RestoreException("disk full")
            viewModel.startRestore(BACKUP_URI)
            awaitUntil { viewModel.backupState.value.restore.pending != null }

            viewModel.decideRestore(confirm = true)
            awaitUntil { events.contains(RestoreUiEvent.Failed("disk full")) }

            assertNull(viewModel.backupState.value.restore.pending)
            // Only the Restored event makes the screen schedule the relaunch
            // alarm and exit — a failed restore must never trigger one.
            assertTrue(events.none { it is RestoreUiEvent.Restored })
        }

    @Test
    fun dismissRestore_discardsStagedFiles() =
        runTest(testDispatcher) {
            viewModel.startRestore(BACKUP_URI)
            awaitUntil { viewModel.backupState.value.restore.pending != null }

            viewModel.decideRestore(confirm = false)
            scheduler.advanceUntilIdle()

            assertNull(viewModel.backupState.value.restore.pending)
            assertFalse("staging directory must be deleted", staged.root.exists())
        }

    @Test
    fun startRestore_whileValidating_isIgnored() =
        runTest(testDispatcher) {
            collectEvents()
            val validating = CountDownLatch(1)
            val release = CountDownLatch(1)
            restorer.validateImpl = {
                validating.countDown()
                release.await(5, TimeUnit.SECONDS)
                RestoreValidation.Valid(PLAN)
            }

            viewModel.startRestore(BACKUP_URI)
            // Advance so the launched coroutine reaches the blocked IO call.
            scheduler.advanceUntilIdle()
            assertTrue(validating.await(5, TimeUnit.SECONDS))
            viewModel.startRestore("content://other/backup.zip")
            release.countDown()
            awaitUntil { viewModel.backupState.value.restore.pending != null }

            assertEquals(listOf(BACKUP_URI), restorer.openedUris)
            assertEquals(listOf(BACKUP_URI), restorer.stagedUris)
        }

    @Test
    fun startRestore_nullUri_isIgnored() =
        runTest(testDispatcher) {
            viewModel.startRestore(null)
            scheduler.advanceUntilIdle()

            assertTrue(restorer.openedUris.isEmpty())
            assertTrue(restorer.stagedUris.isEmpty())
            assertNull(viewModel.backupState.value.restore.pending)
        }

    private fun createViewModel(): SettingsViewModel =
        SettingsViewModel(
            vehicleRepository = VehicleRepository(database.vehicleDao()),
            selectionStore = FakeVehicleSelectionStore(),
            backupController = BackupController(SharedPrefsBackupSettingsStore(appContext), backupManager()),
            backupRestorer = restorer,
            themeSettingsStore = SharedPrefsThemeSettingsStore(appContext),
            timelineSettingsStore = FakeTimelineSettingsStore(),
        )

    private fun backupManager(): BackupManager =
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
                settingsStore = SharedPrefsBackupSettingsStore(appContext),
                databaseBackup = RoomDatabaseBackup { database },
                documentsWriterFactory = { FakeDocumentsWriter() },
            ),
        )

    /**
     * Subscribes to the restore events BEFORE any action runs, so nothing is
     * dropped (the flow has no replay); backgroundScope keeps collecting for
     * the whole test without blocking runTest completion. Unconfined so that
     * emissions from the ViewModel's Dispatchers.IO hop resume the collector
     * immediately on the emitting thread, independent of the test scheduler.
     */
    private fun TestScope.collectEvents() {
        backgroundScope.launch(UnconfinedTestDispatcher(scheduler)) {
            viewModel.restoreEvents.collect { events += it }
        }
        scheduler.advanceUntilIdle()
    }

    /**
     * Waits for [condition] while the real IO dispatcher does its work: the
     * ViewModel hops to Dispatchers.IO, so resumptions arrive from outside the
     * test scheduler and need a small real pause between advances.
     */
    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MILLIS
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out waiting for the restore flow" }
            scheduler.advanceUntilIdle()
            if (condition()) break
            Thread.sleep(SLEEP_MILLIS)
        }
    }

    private fun stagedRestore(): StagedRestore {
        val root = temp.newFolder("staged")
        val databaseFile = File(root, "carcare.db")
        databaseFile.writeText("STAGED DB")
        val attachments = File(root, "attachments")
        attachments.mkdirs()
        return StagedRestore(root, databaseFile, attachments, PLAN)
    }

    /** Records every call; behavior is steered by [validation]/[performError]. */
    private class FakeBackupRestorer(
        val staged: StagedRestore,
    ) : BackupRestorer {
        val openedUris = mutableListOf<String>()
        val stagedUris = mutableListOf<String>()
        val performed = mutableListOf<StagedRestore>()
        var validation: RestoreValidation = RestoreValidation.Valid(staged.plan)
        var performError: Exception? = null
        var openable = true
        var validateImpl: (InputStream) -> RestoreValidation = { validation }

        override fun openBackup(uri: String): InputStream? =
            if (openable) {
                openedUris += uri
                ByteArrayInputStream(ByteArray(1))
            } else {
                null
            }

        override fun validate(zip: InputStream): RestoreValidation = validateImpl(zip)

        override fun stage(uri: String): StagedRestore {
            stagedUris += uri
            return staged
        }

        override fun performRestore(staged: StagedRestore) {
            performError?.let { throw it }
            performed += staged
        }
    }

    private companion object {
        const val BACKUP_URI = "content://test/backup.zip"
        const val TIMEOUT_MILLIS = 5_000L
        const val SLEEP_MILLIS = 20L
        val PLAN =
            RestorePlan(
                createdAtEpochMillis = 1_763_000_000_000L,
                csvRowCounts = mapOf("vehicles.csv" to 1),
                attachmentCount = 0,
            )
    }
}
