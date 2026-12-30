package com.carcarehelper.app.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.OperationRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Migration v9 → v10 against a real database file, same hand-rolled approach
 * as [Migration8To9Test] (no room-testing artifact): the v9 database is
 * created from the DDL of the v9 schema (the v8 tables with the rebuilt
 * `insurances` in its `typeName` shape — the routine-service flags are still
 * on both tables), seeded and stamped as version 9. Opening it through Room
 * with the real migration must succeed — Room's post-migration validation
 * throws unless [CarCareDatabase.MIGRATION_9_10] produces exactly the v10
 * shapes WITHOUT the flag columns. The critical assertion is the item rows:
 * `operations` is the CASCADE parent of `operation_items`, so a naive
 * parent-first rebuild would silently delete every item row — the rebuild must
 * keep them all (and the AUTOINCREMENT sequence must continue past the copied
 * ids).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Migration9To10Test {
    private lateinit var dbFile: File

    @Before
    fun setUp() {
        dbFile = RuntimeEnvironment.getApplication().getDatabasePath(DB_NAME)
        dbFile.parentFile?.mkdirs()
        dbFile.delete()
    }

    @After
    fun tearDown() {
        dbFile.delete()
    }

    @Test
    fun migrates_dropsFlagColumns_keepsEveryRowIncludingItems() {
        createV9Database()
        val database =
            Room
                .databaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    CarCareDatabase::class.java,
                    DB_NAME,
                ).addMigrations(*ALL_MIGRATIONS)
                .allowMainThreadQueries()
                .build()
        try {
            runTest {
                // Operations survived with every copied column, flags gone.
                val operationDao = database.operationDao()
                val operations = operationDao.getAll()
                assertEquals(2, operations.size)
                val serviced = operations.first { it.title == "ТО-4" }
                assertEquals(ODOMETER_KM, serviced.odometerKm)
                assertEquals(4_500L, serviced.totalCost)
                val repair = operations.first { it.title == "Body repair" }
                assertEquals(null, repair.odometerKm)

                // The item rows are the migration's reason to exist: the
                // CASCADE child of a dropped parent must not have been
                // emptied by the rebuild.
                val items = operationDao.getItemsForOperation(SERVICED_OPERATION_ID)
                assertEquals(listOf("Замена масла", "Масло 5W-30"), items.map { it.name })
                assertEquals(listOf(4_000L, 6_000L), items.map { it.cost })

                // Parts survived, plain and archived both.
                val parts = database.partDao().getAll()
                assertEquals(2, parts.size)
                val oil = parts.first { it.name == "Engine oil" }
                assertEquals(19_000L, oil.installedEpochDay)
                assertEquals(90_000, oil.installedKm)
                assertNotNull(parts.first { it.name == "Brake pads" }.removedEpochDay)

                // A fresh insert lands past every copied id (AUTOINCREMENT
                // continuity through the table rebuild).
                val repository = OperationRepository(operationDao)
                val newId =
                    repository.save(
                        OperationParams(
                            vehicleId = VEHICLE_ID,
                            epochDay = 20_000,
                            category = OperationCategory.OTHER,
                            title = "After migration",
                        ),
                    )
                assertTrue(newId > REPAIRED_OPERATION_ID)
            }
        } finally {
            database.close()
        }

        // The raw file no longer carries the flag columns.
        val operationsColumns = columnNames(TABLE_OPERATIONS)
        assertFalse(operationsColumns.contains("isMaintenance"))
        assertFalse(columnNames(TABLE_PARTS).contains("isRoutineService"))
    }

    /** Table column names read straight from the migrated file. */
    private fun columnNames(table: String): List<String> {
        val db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
        return db.use { connection ->
            connection
                .rawQuery("PRAGMA table_info(`$table`)", emptyArray())
                .use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            add(cursor.getString(1))
                        }
                    }
                }
        }
    }

    /**
     * Creates the v9 database: every CREATE statement of the v9 schema (the
     * v8 tables; the only v9 change was the rebuilt `insurances` with its
     * `typeName` shape), seeded with two operations (one carrying item rows),
     * two parts — then stamps version 9.
     */
    private fun createV9Database() {
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.use {
            V9_CREATE_STATEMENTS.forEach { statement -> it.execSQL(statement) }
            it.execSQL(
                "INSERT INTO `vehicles` (`id`, `name`, `make`, `model`, `createdAtEpochDay`) " +
                    "VALUES ($VEHICLE_ID, 'Daily', 'Toyota', 'Corolla', 18000)",
            )
            it.execSQL(
                "INSERT INTO `operations` (`id`, `vehicleId`, `epochDay`, `odometerKm`, `category`, " +
                    "`title`, `partsCost`, `laborCost`, `totalCost`, `isMaintenance`) " +
                    "VALUES ($SERVICED_OPERATION_ID, $VEHICLE_ID, 19500, $ODOMETER_KM, 'MAINTENANCE', " +
                    "'ТО-4', 6000, 4000, 4500, 1)",
            )
            it.execSQL(
                "INSERT INTO `operations` (`id`, `vehicleId`, `epochDay`, `category`, `title`, " +
                    "`isMaintenance`) " +
                    "VALUES ($REPAIRED_OPERATION_ID, $VEHICLE_ID, 19800, 'REPAIR', 'Body repair', 0)",
            )
            it.execSQL(
                "INSERT INTO `operation_items` (`operationId`, `kind`, `name`, `cost`, `sortOrder`) " +
                    "VALUES ($SERVICED_OPERATION_ID, 'WORK', 'Замена масла', 4000, 0)",
            )
            it.execSQL(
                "INSERT INTO `operation_items` (`operationId`, `kind`, `name`, `cost`, `sortOrder`) " +
                    "VALUES ($SERVICED_OPERATION_ID, 'PART', 'Масло 5W-30', 6000, 1)",
            )
            it.execSQL(
                "INSERT INTO `parts` (`id`, `vehicleId`, `name`, `installedEpochDay`, `installedKm`, " +
                    "`status`, `isRoutineService`) " +
                    "VALUES (1, $VEHICLE_ID, 'Engine oil', 19000, 90000, 'ACTIVE', 1)",
            )
            it.execSQL(
                "INSERT INTO `parts` (`id`, `vehicleId`, `name`, `installedEpochDay`, `status`, " +
                    "`removedEpochDay`, `removedKm`, `isRoutineService`) " +
                    "VALUES (2, $VEHICLE_ID, 'Brake pads', 18500, 'REPLACED', 19500, 95000, 0)",
            )
            it.version = 9
        }
    }

    private companion object {
        const val DB_NAME = "migration-9-to-10-test.db"
        const val VEHICLE_ID = 1L
        const val SERVICED_OPERATION_ID = 10L
        const val REPAIRED_OPERATION_ID = 11L
        const val ODOMETER_KM = 100_000
        const val TABLE_OPERATIONS = "operations"
        const val TABLE_PARTS = "parts"

        /** The full migration chain, as the app registers it. */
        val ALL_MIGRATIONS =
            arrayOf(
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
            )

        /** The DDL of the v9 schema, table by table. */
        val V9_CREATE_STATEMENTS =
            listOf(
                "CREATE TABLE IF NOT EXISTS `vehicles` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`name` TEXT NOT NULL, `make` TEXT NOT NULL, `model` TEXT NOT NULL, `year` INTEGER, " +
                    "`vin` TEXT, `stsNumber` TEXT, `createdAtEpochDay` INTEGER NOT NULL)",
                "CREATE TABLE IF NOT EXISTS `odometer_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `epochDay` INTEGER NOT NULL, `km` INTEGER NOT NULL, `note` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_odometer_entries_vehicleId` ON `odometer_entries` (`vehicleId`)",
                "CREATE TABLE IF NOT EXISTS `operations` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `epochDay` INTEGER NOT NULL, `odometerKm` INTEGER, " +
                    "`category` TEXT NOT NULL, `title` TEXT NOT NULL, `details` TEXT, `partsCost` INTEGER, " +
                    "`laborCost` INTEGER, `totalCost` INTEGER, `place` TEXT, `comment` TEXT, " +
                    "`isMaintenance` INTEGER NOT NULL DEFAULT 0, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_operations_vehicleId` ON `operations` (`vehicleId`)",
                "CREATE TABLE IF NOT EXISTS `operation_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`operationId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                    "`cost` INTEGER, `sortOrder` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`operationId`) REFERENCES `operations`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_operation_items_operationId` ON `operation_items` (`operationId`)",
                "CREATE TABLE IF NOT EXISTS `parts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `name` TEXT NOT NULL, `tag` TEXT, " +
                    "`installedEpochDay` INTEGER NOT NULL, `installedKm` INTEGER, `intervalKm` INTEGER, " +
                    "`intervalMonths` INTEGER, `status` TEXT NOT NULL, `removedEpochDay` INTEGER, " +
                    "`removedKm` INTEGER, `operationId` INTEGER, `notes` TEXT, " +
                    "`isRoutineService` INTEGER NOT NULL DEFAULT 0, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_parts_vehicleId` ON `parts` (`vehicleId`)",
                "CREATE TABLE IF NOT EXISTS `tire_sets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `brand` TEXT NOT NULL, `model` TEXT, `size` TEXT, " +
                    "`season` TEXT NOT NULL, `status` TEXT NOT NULL, `installedEpochDay` INTEGER, " +
                    "`installedKm` INTEGER, `removedEpochDay` INTEGER, `removedKm` INTEGER, `notes` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_tire_sets_vehicleId` ON `tire_sets` (`vehicleId`)",
                "CREATE TABLE IF NOT EXISTS `tire_set_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`tireSetId` INTEGER NOT NULL, `epochDay` INTEGER NOT NULL, `installed` INTEGER NOT NULL, " +
                    "`km` INTEGER, FOREIGN KEY(`tireSetId`) REFERENCES `tire_sets`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_tire_set_events_tireSetId` ON `tire_set_events` (`tireSetId`)",
                "CREATE TABLE IF NOT EXISTS `insurances` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `typeName` TEXT NOT NULL, `insurer` TEXT, " +
                    "`policyNumber` TEXT, `startEpochDay` INTEGER, `endEpochDay` INTEGER NOT NULL, " +
                    "`cost` INTEGER, `notes` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_insurances_vehicleId` ON `insurances` (`vehicleId`)",
                "CREATE TABLE IF NOT EXISTS `service_presets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`name` TEXT NOT NULL, `contact` TEXT, `address` TEXT, `typicalWork` TEXT, `mapsUrl` TEXT)",
                "CREATE TABLE IF NOT EXISTS `planned_maintenance` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `presetId` INTEGER, `title` TEXT NOT NULL, " +
                    "`dueEpochDay` INTEGER, `dueKm` INTEGER, `status` TEXT NOT NULL, `notes` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_planned_maintenance_vehicleId` " +
                    "ON `planned_maintenance` (`vehicleId`)",
                "CREATE TABLE IF NOT EXISTS `attachments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`ownerType` TEXT NOT NULL, `ownerId` INTEGER NOT NULL, `fileName` TEXT NOT NULL, " +
                    "`mimeType` TEXT NOT NULL, `createdAtEpochDay` INTEGER NOT NULL)",
                "CREATE INDEX IF NOT EXISTS `index_attachments_ownerType_ownerId` " +
                    "ON `attachments` (`ownerType`, `ownerId`)",
                "CREATE TABLE IF NOT EXISTS `oil_checks` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `vehicleId` INTEGER NOT NULL, " +
                    "`epochDay` INTEGER NOT NULL, `odometerKm` INTEGER, `levelPercent` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_oil_checks_vehicleId` ON `oil_checks` (`vehicleId`)",
                "CREATE TABLE IF NOT EXISTS `oil_reminder` (" +
                    "`vehicleId` INTEGER NOT NULL, `intervalDays` INTEGER NOT NULL, `intervalKm` INTEGER, " +
                    "PRIMARY KEY(`vehicleId`), " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
    }
}
