package com.carcarehelper.app.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.carcarehelper.app.data.db.entity.TodoItemEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Migration v10 → v11 against a real database file, same hand-rolled approach
 * as [Migration9To10Test] (no room-testing artifact): the v10 database is
 * created from the DDL of the v10 schema (the v9 tables with the rebuilt
 * `operations`/`parts` shapes — the routine-service flags are already gone),
 * seeded and stamped as version 10. Opening it through Room with the real
 * migration must succeed — Room's post-migration validation throws unless
 * [CarCareDatabase.MIGRATION_10_11] produces exactly the shapes of the
 * exported 11.json. The migration's whole job is one fresh `todo_items`
 * table: it must be present and EMPTY after the jump (nothing is backfilled),
 * leave the seeded v10 rows untouched, and accept fresh inserts afterwards.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Migration10To11Test {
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
    fun migrates_createsEmptyTodoItemsTable_keepsExistingRows() {
        createV10Database()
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
                // The fresh table starts empty — no backfill for a new feature.
                val initialTodos = database.todoItemDao.observeActiveForVehicle(VEHICLE_ID).first()
                assertTrue(initialTodos.isEmpty())

                // And it plays by the entity rules: a fresh insert works end to end.
                val newId =
                    database.todoItemDao.upsert(
                        TodoItemEntity(vehicleId = VEHICLE_ID, title = "After migration", createdAtEpochDay = 20_000),
                    )
                val activeTodos = database.todoItemDao.observeActiveForVehicle(VEHICLE_ID).first()
                assertEquals(listOf("After migration"), activeTodos.map { it.title })
                assertEquals(1L, newId)

                // The seeded v10 rows are untouched by the fresh-table jump.
                assertEquals(1, database.operationDao().getAll().size)
                assertEquals(1, database.partDao().getAll().size)
            }
        } finally {
            database.close()
        }

        // The raw file carries the new table with exactly the exported columns.
        assertEquals(
            listOf(
                "id",
                "vehicleId",
                "title",
                "note",
                "dueAtEpochDay",
                "remindBeforeMinutes",
                "completedAtEpochDay",
                "createdAtEpochDay",
            ),
            columnNames(TABLE_TODO_ITEMS),
        )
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
     * Creates the v10 database: every CREATE statement of the v10 schema (the
     * v9 tables with the flag columns already dropped), seeded with one
     * operation and one part — then stamps version 10.
     */
    private fun createV10Database() {
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.use {
            V10_CREATE_STATEMENTS.forEach { statement -> it.execSQL(statement) }
            it.execSQL(
                "INSERT INTO `vehicles` (`id`, `name`, `make`, `model`, `createdAtEpochDay`) " +
                    "VALUES ($VEHICLE_ID, 'Daily', 'Toyota', 'Corolla', 18000)",
            )
            it.execSQL(
                "INSERT INTO `operations` (`id`, `vehicleId`, `epochDay`, `odometerKm`, `category`, " +
                    "`title`, `partsCost`, `laborCost`, `totalCost`) " +
                    "VALUES ($OPERATION_ID, $VEHICLE_ID, 19500, $ODOMETER_KM, 'MAINTENANCE', 'ТО-4', 6000, 4000, 4500)",
            )
            it.execSQL(
                "INSERT INTO `parts` (`id`, `vehicleId`, `name`, `installedEpochDay`, `installedKm`, `status`) " +
                    "VALUES (1, $VEHICLE_ID, 'Engine oil', 19000, 90000, 'ACTIVE')",
            )
            it.version = 10
        }
    }

    private companion object {
        const val DB_NAME = "migration-10-to-11-test.db"
        const val VEHICLE_ID = 1L
        const val OPERATION_ID = 10L
        const val ODOMETER_KM = 100_000
        const val TABLE_TODO_ITEMS = "todo_items"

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

        /** The DDL of the v10 schema, table by table. */
        val V10_CREATE_STATEMENTS =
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
