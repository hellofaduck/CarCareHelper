package com.carcarehelper.app.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import com.carcarehelper.app.backup.BackupController
import com.carcarehelper.app.backup.BackupDataSources
import com.carcarehelper.app.backup.BackupManager
import com.carcarehelper.app.backup.BackupManagerDeps
import com.carcarehelper.app.backup.FakeDocumentsWriter
import com.carcarehelper.app.backup.SharedPrefsBackupSettingsStore
import com.carcarehelper.app.core.backup.BackupPolicy
import com.carcarehelper.app.core.toKdx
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
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Compose UI tests for the Backup card on the Settings tab: status display,
 * the manual "back up now" flow (real [BackupManager] over an in-memory
 * database + [FakeDocumentsWriter]) and disabling the folder.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupSectionTest {
    private val composeRule = createComposeRule()

    /**
     * The database closes only AFTER the compose rule fully finished, so no
     * ViewModel-scope coroutine or uiState collector can start a DB call on a
     * closed database during teardown — same issue-#25 teardown race as
     * TimelineScreenTest. See [CloseRoomAfterComposeRule].
     */
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(CloseRoomAfterComposeRule { if (::database.isInitialized) database else null })
            .around(composeRule)

    private val appContext = RuntimeEnvironment.getApplication()
    private lateinit var database: CarCareDatabase
    private lateinit var store: SharedPrefsBackupSettingsStore
    private val writer = FakeDocumentsWriter()

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(appContext, CarCareDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        store = SharedPrefsBackupSettingsStore(appContext)
    }

    @Test
    fun unconfigured_showsHintAndChooseFolderButton() {
        seedVehicle()

        setSettingsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Choose folder").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Backup").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Choose folder").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun configured_showsLastBackupAndActions() {
        store.setTreeUri(TREE_URI)
        store.setLastBackup(1_763_000_000_000L, "CarCareHelper-backup-2026-11-13.zip")
        seedVehicle()

        setSettingsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Back up now").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Last backup:", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Change folder").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Disable").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun backupNow_runsManager_andShowsSuccessSnackbar() {
        store.setTreeUri(TREE_URI)
        seedVehicle()

        setSettingsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Back up now").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Back up now").performScrollTo().performClick()

        val expectedName = BackupPolicy.fileNameFor(LocalDate.now().toKdx())
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule
                .onAllNodesWithText("Backup created:", substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        assertEquals(listOf(expectedName), writer.writes.map { it.name })
        assertEquals(expectedName, store.lastBackupFileName())
    }

    @Test
    fun disable_clearsFolder_andReturnsToHint() {
        store.setTreeUri(TREE_URI)
        seedVehicle()

        setSettingsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Disable").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Disable").performScrollTo().performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Choose folder").fetchSemanticsNodes().isNotEmpty()
        }
        assertNull(store.treeUri())
        assertTrue(writer.writes.isEmpty())
    }

    private fun setSettingsContent() {
        val dataSources =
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
            )
        val manager =
            BackupManager(
                appContext,
                BackupManagerDeps(
                    dataSources = dataSources,
                    settingsStore = store,
                    databaseBackup = RoomDatabaseBackup { database },
                    documentsWriterFactory = { writer },
                ),
            )
        composeRule.setContent {
            CarCareHelperTheme {
                SettingsScreen(
                    vehicleRepository = VehicleRepository(database.vehicleDao()),
                    selectionStore = FakeVehicleSelectionStore(),
                    backupController = BackupController(store, manager),
                )
            }
        }
    }

    private fun seedVehicle(): Long =
        runBlocking {
            VehicleRepository(database.vehicleDao())
                .save(VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000))
        }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
        const val TREE_URI = "content://test/tree"
    }
}
