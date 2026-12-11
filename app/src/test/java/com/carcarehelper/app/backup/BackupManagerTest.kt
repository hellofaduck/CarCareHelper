package com.carcarehelper.app.backup

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import com.carcarehelper.app.core.backup.BackupPolicy
import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.RoomDatabaseBackup
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import com.carcarehelper.app.data.db.entity.InsuranceType
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationItemKind
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.repository.AttachmentParams
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceParams
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilCheckParams
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationItemParams
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceParams
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.ServicePresetParams
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.TireSetParams
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDate
import java.util.zip.ZipInputStream

/**
 * Full [BackupManager] runs against a REAL file-backed Room database (WAL on)
 * and the in-memory [FakeDocumentsWriter]: one policy-named zip with manifest,
 * CSVs, the checkpointed db copy and attachments; same-day reruns overwrite;
 * stale backups rotate away; failures land in the settings store.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupManagerTest {
    private val appContext: Context = RuntimeEnvironment.getApplication()
    private lateinit var database: CarCareDatabase
    private lateinit var store: SharedPrefsBackupSettingsStore
    private lateinit var writer: FakeDocumentsWriter

    @Before
    fun setUp() {
        database =
            Room
                .databaseBuilder(appContext, CarCareDatabase::class.java, TEST_DB_NAME)
                .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                .allowMainThreadQueries()
                .build()
        store = SharedPrefsBackupSettingsStore(appContext)
        store.setTreeUri(TREE_URI)
        writer = FakeDocumentsWriter(initialNames = listOf(STALE_BACKUP_NAME, FOREIGN_FILE_NAME))
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun runBackup_writesZipWithManifestCsvsDatabaseAndAttachments_andRotatesStaleFiles() {
        seedGarage()
        val today = LocalDate.of(2026, 11, 21)

        val result = runBlocking { manager().runBackup(today) }

        val expectedName = BackupPolicy.fileNameFor(today.toKdx())
        assertEquals(BackupResult.Success(expectedName), result)

        // Exactly one write, created fresh (that name did not exist before).
        assertEquals(1, writer.writes.size)
        val write = writer.writes.single()
        assertEquals(expectedName, write.name)
        assertEquals(FakeDocumentsWriter.Mode.CREATED, write.mode)
        assertEquals("application/zip", write.mimeType)

        val entries = zipEntries(writer.bytesOf(expectedName))
        assertTrue("manifest.json missing", entries.containsKey("manifest.json"))

        // Header row + the two seeded operations.
        val operationsCsv = entries.getValue("operations.csv").decodeToString()
        assertEquals(3, operationsCsv.lines().count { it.isNotBlank() })
        assertTrue(entries.containsKey("parts.csv"))
        assertTrue(entries.containsKey("tiresets.csv"))
        assertTrue(entries.containsKey("insurances.csv"))
        assertTrue(entries.containsKey("odometer.csv"))

        // Every entity table has its CSV: twelve per-entity files in total —
        // operation-items.csv joined as the ninth (right after odometer.csv),
        // tire-set-events.csv as the tenth, then the two oil tables.
        assertTrue(entries.containsKey("vehicles.csv"))
        assertTrue(entries.containsKey("planned-maintenance.csv"))
        assertTrue(entries.containsKey("service-presets.csv"))
        assertTrue(entries.containsKey("operation-items.csv"))
        assertTrue(entries.containsKey("tire-set-events.csv"))
        assertTrue(entries.containsKey("oil-checks.csv"))
        assertTrue(entries.containsKey("oil-reminders.csv"))
        assertEquals(12, entries.keys.count { it.endsWith(".csv") })

        // Header row + the seeded check; the reminder config row names its car.
        val oilChecksCsv = entries.getValue("oil-checks.csv").decodeToString()
        assertEquals(2, oilChecksCsv.lines().count { it.isNotBlank() })
        assertTrue(oilChecksCsv.contains("2026-10-15"))
        assertTrue(oilChecksCsv.contains("90"))
        val oilRemindersCsv = entries.getValue("oil-reminders.csv").decodeToString()
        assertEquals(2, oilRemindersCsv.lines().count { it.isNotBlank() })
        assertTrue(oilRemindersCsv.contains(";14"))

        // Header row + the two seeded item lines of the serviced operation.
        val operationItemsCsv = entries.getValue("operation-items.csv").decodeToString()
        assertEquals(3, operationItemsCsv.lines().count { it.isNotBlank() })
        assertTrue(operationItemsCsv.contains("Замена масла"))
        assertTrue(operationItemsCsv.contains("PART"))

        // The vehicle CSV carries the identity columns (VIN, СТС number).
        val vehiclesCsv = entries.getValue("vehicles.csv").decodeToString()
        assertEquals(2, vehiclesCsv.lines().count { it.isNotBlank() })
        assertTrue(vehiclesCsv.contains(VEHICLE_VIN))
        assertTrue(vehiclesCsv.contains(VEHICLE_STS_NUMBER))
        val plannedCsv = entries.getValue("planned-maintenance.csv").decodeToString()
        assertEquals(2, plannedCsv.lines().count { it.isNotBlank() })
        val presetsCsv = entries.getValue("service-presets.csv").decodeToString()
        assertEquals(2, presetsCsv.lines().count { it.isNotBlank() })

        // The db copy is a real SQLite file that survived the WAL checkpoint
        // (the rows above live in it, not only in the -wal sidecar).
        val dbEntry = entries.getValue("database/$TEST_DB_NAME")
        assertTrue(dbEntry.decodeToString().startsWith("SQLite format 3"))
        assertArrayEquals(ATTACHMENT_BYTES, entries.getValue(ATTACHMENT_NAME))

        // Rotation: the stale backup is gone, the foreign file stays.
        assertTrue(writer.deletedNames.contains(STALE_BACKUP_NAME))
        assertTrue(writer.files.containsKey(FOREIGN_FILE_NAME))

        assertEquals(expectedName, store.lastBackupFileName())
        assertNotNull(store.lastBackupEpochMillis())
        assertNull(store.lastError())
    }

    @Test
    fun runBackup_sameDay_takesOverwritePath_andKeepsExactlyOneBackupFile() {
        seedGarage()
        val today = LocalDate.of(2026, 11, 21)

        runBlocking {
            assertEquals(
                BackupResult.Success(BackupPolicy.fileNameFor(today.toKdx())),
                manager().runBackup(today),
            )
            assertEquals(
                BackupResult.Success(BackupPolicy.fileNameFor(today.toKdx())),
                manager().runBackup(today),
            )
        }

        assertEquals(2, writer.writes.size)
        assertEquals(FakeDocumentsWriter.Mode.OVERWRITTEN, writer.writes[1].mode)
        assertEquals(
            listOf(BackupPolicy.fileNameFor(today.toKdx())),
            writer.files.keys.filter(BackupPolicy::isBackupFile),
        )
    }

    @Test
    fun runBackup_withoutConfiguredFolder_writesNothing() {
        store.setTreeUri(null)

        val result = runBlocking { manager().runBackup(LocalDate.of(2026, 11, 21)) }

        assertEquals(BackupResult.NoFolderConfigured, result)
        assertTrue(writer.writes.isEmpty())
    }

    @Test
    fun runBackup_writerFailure_returnsError_andRecordsItInStore() {
        seedGarage()
        val failingManager =
            BackupManager(
                appContext,
                BackupManagerDeps(
                    dataSources = dataSources(),
                    settingsStore = store,
                    databaseBackup = RoomDatabaseBackup { database },
                    documentsWriterFactory = { FailingDocumentsWriter() },
                ),
            )

        val result = runBlocking { failingManager.runBackup(LocalDate.of(2026, 11, 21)) }

        assertTrue("expected Error, was $result", result is BackupResult.Error)
        assertEquals("disk full", (result as BackupResult.Error).message)
        assertEquals("disk full", store.lastError())
    }

    private fun manager(): BackupManager =
        BackupManager(
            appContext,
            BackupManagerDeps(
                dataSources = dataSources(),
                settingsStore = store,
                databaseBackup = RoomDatabaseBackup { database },
                documentsWriterFactory = { writer },
            ),
        )

    private fun dataSources() =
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

    /** Vehicle + one row in every backed-up table, plus a real attachment file. */
    private fun seedGarage() {
        val day = LocalDate.of(2026, 10, 15).toEpochDay()
        runBlocking {
            val vehicleRepository = VehicleRepository(database.vehicleDao())
            val vehicleId =
                vehicleRepository.save(
                    VehicleParams(
                        name = "Daily",
                        make = "Toyota",
                        model = "Corolla",
                        year = 2019,
                        vin = VEHICLE_VIN,
                        stsNumber = VEHICLE_STS_NUMBER,
                        createdAtEpochDay = day,
                    ),
                )
            val operations = OperationRepository(database.operationDao())
            val servicedOperationId =
                operations.save(
                    OperationParams(
                        vehicleId = vehicleId,
                        epochDay = day,
                        odometerKm = 100_000,
                        category = OperationCategory.MAINTENANCE,
                        title = "Oil change",
                        totalCost = 4_500,
                    ),
                )
            seedOperationItems(operations, servicedOperationId)
            operations.save(
                OperationParams(
                    vehicleId = vehicleId,
                    epochDay = day + 10,
                    category = OperationCategory.TIRE_SERVICE,
                    title = "Tire swap",
                    totalCost = 2_000,
                ),
            )
            OdometerRepository(database.odometerDao())
                .add(OdometerEntryParams(vehicleId = vehicleId, epochDay = day, km = 100_000))
            PartRepository(database.partDao())
                .save(
                    PartParams(
                        vehicleId = vehicleId,
                        name = "Engine oil",
                        installedEpochDay = day,
                        installedKm = 100_000,
                        intervalKm = 10_000,
                        status = PartStatus.ACTIVE,
                    ),
                )
            TireSetRepository(database.tireSetDao(), database.tireSetEventDao())
                .save(
                    TireSetParams(
                        vehicleId = vehicleId,
                        brand = "Nokian",
                        season = TireSeason.WINTER,
                        status = TireSetStatus.INSTALLED,
                    ),
                )
            InsuranceRepository(database.insuranceDao())
                .save(
                    InsuranceParams(
                        vehicleId = vehicleId,
                        type = InsuranceType.OSAGO,
                        endEpochDay = day + 300,
                    ),
                )
            val presetId =
                ServicePresetRepository(database.servicePresetDao())
                    .save(
                        ServicePresetParams(
                            name = "Гараж у Петровича",
                            contact = "+7 900 000-00-00",
                            address = "ул. Садовая, 1",
                        ),
                    )
            PlannedMaintenanceRepository(database.plannedMaintenanceDao())
                .save(
                    PlannedMaintenanceParams(
                        vehicleId = vehicleId,
                        presetId = presetId,
                        title = "Большое ТО",
                        dueEpochDay = day + 90,
                        dueKm = 115_000,
                        status = PlannedMaintenanceStatus.PLANNED,
                    ),
                )
            AttachmentRepository(database.attachmentDao())
                .add(
                    AttachmentParams(
                        ownerType = AttachmentOwnerType.VEHICLE,
                        ownerId = vehicleId,
                        fileName = ATTACHMENT_NAME,
                        mimeType = "image/jpeg",
                        createdAtEpochDay = day,
                    ),
                )
            OilRepository(database.oilCheckDao, database.oilReminderDao).let { oil ->
                oil.setReminderInterval(vehicleId, 14)
                oil.recordCheck(
                    OilCheckParams(vehicleId = vehicleId, epochDay = day, odometerKm = 100_000, levelPercent = 90),
                )
            }
        }
        val attachmentFile = File(appContext.filesDir, ATTACHMENT_NAME)
        attachmentFile.parentFile?.mkdirs()
        attachmentFile.writeBytes(ATTACHMENT_BYTES)
    }

    /** One priced work line + one part line on the serviced operation. */
    private suspend fun seedOperationItems(
        operations: OperationRepository,
        operationId: Long,
    ) {
        operations.saveItems(
            operationId,
            listOf(
                OperationItemParams(
                    operationId = operationId,
                    kind = OperationItemKind.WORK,
                    name = "Замена масла",
                    cost = 1_500,
                    sortOrder = 0,
                ),
                OperationItemParams(
                    operationId = operationId,
                    kind = OperationItemKind.PART,
                    name = "Масло 5W-30 (5 л)",
                    cost = 3_000,
                    sortOrder = 1,
                ),
            ),
        )
    }

    private fun zipEntries(zipBytes: ByteArray): Map<String, ByteArray> =
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            buildMap {
                var entry = zip.nextEntry
                while (entry != null) {
                    put(entry.name, zip.readBytes())
                    entry = zip.nextEntry
                }
            }
        }

    /** Writer double whose only job is failing the write. */
    private class FailingDocumentsWriter : DocumentsWriter {
        override fun listNames(): List<String> = emptyList()

        override fun overwriteOrCreate(
            name: String,
            mimeType: String,
            write: (OutputStream) -> Unit,
        ): Nothing = throw IOException("disk full")

        override fun delete(name: String): Boolean = false
    }

    private companion object {
        const val TEST_DB_NAME = "backup-test.db"
        const val TREE_URI = "content://test/tree"
        const val FOREIGN_FILE_NAME = "notes.txt"
        const val VEHICLE_VIN = "XW8ZZZ0J012345678"
        const val VEHICLE_STS_NUMBER = "99 77 123456"
        val STALE_BACKUP_NAME = BackupPolicy.fileNameFor(LocalDate.of(2020, 1, 1).toKdx())
        const val ATTACHMENT_NAME = "attachments/stub-sts.jpg"
        val ATTACHMENT_BYTES = byteArrayOf(1, 2, 3, 4, 5)
    }
}
