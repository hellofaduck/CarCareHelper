package com.carcarehelper.app.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.carcarehelper.app.data.db.entity.OperationItemEntity
import com.carcarehelper.app.data.db.entity.OperationItemKind
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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
 * Migration v2 → v3 against a real database file, same hand-rolled approach
 * as [Migration1To2Test] (no room-testing artifact): the v2 database is
 * created from the DDL of schemas/.../2.json, seeded and stamped as version
 * 2. Opening it through Room with the real migration must succeed — Room's
 * post-migration validation throws unless [CarCareDatabase.MIGRATION_2_3]
 * produces exactly the schema of 3.json — and the seeded operation must
 * survive while the new `operation_items` table accepts rows, orders them by
 * sortOrder and cascades on operation delete.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Migration2To3Test {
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
    fun migratesOperations_createsItemTable_preservesData() {
        createV2Database()
        val database =
            Room
                .databaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    CarCareDatabase::class.java,
                    DB_NAME,
                ).addMigrations(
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
                ).allowMainThreadQueries()
                .build()
        try {
            runTest {
                val operation = database.operationDao().getById(OPERATION_ID)
                assertNotNull(operation)
                assertEquals("Oil change", operation?.title)
                assertEquals("Работы:\nЗамена масла (10000)", operation?.details)

                // The new table exists, accepts writes and sorts by sortOrder, id.
                database.operationDao().insertItems(
                    listOf(
                        OperationItemEntity(
                            operationId = OPERATION_ID,
                            kind = OperationItemKind.PART,
                            name = "Фильтр (1 шт.)",
                            sortOrder = 1,
                        ),
                        OperationItemEntity(
                            operationId = OPERATION_ID,
                            kind = OperationItemKind.WORK,
                            name = "Замена масла",
                            cost = 10_000,
                            sortOrder = 0,
                        ),
                    ),
                )
                val items = database.operationDao().getItemsForOperation(OPERATION_ID)
                assertEquals(listOf("Замена масла", "Фильтр (1 шт.)"), items.map { item -> item.name })
                assertEquals(listOf(OperationItemKind.WORK, OperationItemKind.PART), items.map { item -> item.kind })
                assertEquals(10_000L, items[0].cost)
                assertEquals(null, items[1].cost)

                // Deleting the parent operation cascades to its item rows.
                database.operationDao().deleteById(OPERATION_ID)
                assertTrue(database.operationDao().getItemsForOperation(OPERATION_ID).isEmpty())
            }
        } finally {
            database.close()
        }
    }

    /** Creates the v2 database: every CREATE statement from schemas/.../2.json, one vehicle and one operation. */
    private fun createV2Database() {
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.use {
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `vehicles` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`name` TEXT NOT NULL, `make` TEXT NOT NULL, `model` TEXT NOT NULL, `year` INTEGER, " +
                    "`vin` TEXT, `stsNumber` TEXT, `createdAtEpochDay` INTEGER NOT NULL)",
            )
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `odometer_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `epochDay` INTEGER NOT NULL, `km` INTEGER NOT NULL, `note` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            it.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_odometer_entries_vehicleId` " +
                    "ON `odometer_entries` (`vehicleId`)",
            )
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `operations` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `epochDay` INTEGER NOT NULL, `odometerKm` INTEGER, " +
                    "`category` TEXT NOT NULL, `title` TEXT NOT NULL, `details` TEXT, `partsCost` INTEGER, " +
                    "`laborCost` INTEGER, `totalCost` INTEGER, `place` TEXT, `comment` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            it.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_vehicleId` ON `operations` (`vehicleId`)")
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `parts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `name` TEXT NOT NULL, `tag` TEXT, " +
                    "`installedEpochDay` INTEGER NOT NULL, `installedKm` INTEGER, `intervalKm` INTEGER, " +
                    "`intervalMonths` INTEGER, `status` TEXT NOT NULL, `operationId` INTEGER, `notes` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            it.execSQL("CREATE INDEX IF NOT EXISTS `index_parts_vehicleId` ON `parts` (`vehicleId`)")
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `tire_sets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `brand` TEXT NOT NULL, `model` TEXT, `size` TEXT, " +
                    "`season` TEXT NOT NULL, `status` TEXT NOT NULL, `installedEpochDay` INTEGER, " +
                    "`installedKm` INTEGER, `removedEpochDay` INTEGER, `removedKm` INTEGER, `notes` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            it.execSQL("CREATE INDEX IF NOT EXISTS `index_tire_sets_vehicleId` ON `tire_sets` (`vehicleId`)")
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `insurances` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `type` TEXT NOT NULL, `customTypeLabel` TEXT, `insurer` TEXT, " +
                    "`policyNumber` TEXT, `startEpochDay` INTEGER, `endEpochDay` INTEGER NOT NULL, `cost` INTEGER, " +
                    "`notes` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            it.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_insurances_vehicleId` ON `insurances` (`vehicleId`)",
            )
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `service_presets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`name` TEXT NOT NULL, `contact` TEXT, `address` TEXT, `typicalWork` TEXT)",
            )
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `planned_maintenance` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `presetId` INTEGER, `title` TEXT NOT NULL, " +
                    "`dueEpochDay` INTEGER, `dueKm` INTEGER, `status` TEXT NOT NULL, `notes` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            it.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_planned_maintenance_vehicleId` " +
                    "ON `planned_maintenance` (`vehicleId`)",
            )
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `attachments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`ownerType` TEXT NOT NULL, `ownerId` INTEGER NOT NULL, `fileName` TEXT NOT NULL, " +
                    "`mimeType` TEXT NOT NULL, `createdAtEpochDay` INTEGER NOT NULL)",
            )
            it.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_attachments_ownerType_ownerId` " +
                    "ON `attachments` (`ownerType`, `ownerId`)",
            )
            it.execSQL(
                "INSERT INTO `vehicles` (`id`, `name`, `make`, `model`, `createdAtEpochDay`) " +
                    "VALUES (1, 'Daily', 'Toyota', 'Corolla', 20000)",
            )
            it.execSQL(
                "INSERT INTO `operations` (`id`, `vehicleId`, `epochDay`, `category`, `title`, `details`) " +
                    "VALUES ($OPERATION_ID, 1, 20400, 'MAINTENANCE', 'Oil change', 'Работы:\nЗамена масла (10000)')",
            )
            it.version = 2
        }
    }

    private companion object {
        const val DB_NAME = "migration-2-to-3-test.db"
        const val OPERATION_ID = 1L
    }
}
