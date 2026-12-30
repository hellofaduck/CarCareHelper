package com.carcarehelper.app.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.carcarehelper.app.data.db.entity.TireSetStatus
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Migration v1 → v2 against a real database file. The project has no
 * room-testing artifact (no MigrationTestHelper), so the v1 database is
 * created by hand from the DDL exported in schemas/.../1.json, seeded and
 * stamped as version 1. Opening it through Room with the real migrations
 * must succeed — Room's post-migration validation throws unless the chain
 * [CarCareDatabase.MIGRATION_1_2] + [CarCareDatabase.MIGRATION_2_3] produces
 * exactly the schema of the latest 3.json — and the seeded row must survive
 * with the new columns readable and NULL.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Migration1To2Test {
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
    fun migratesTireSets_addsRemovalColumns_preservesData() {
        createV1Database()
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
                val set = database.tireSetDao().getById(TIRE_SET_ID)
                assertNotNull(set)
                assertEquals("Nokian", set?.brand)
                assertEquals(TireSetStatus.INSTALLED, set?.status)
                assertEquals(100_000, set?.installedKm)
                assertNull(set?.removedEpochDay)
                assertNull(set?.removedKm)

                // The new columns exist and accept writes on migrated rows.
                database.tireSetDao().setStatusAndRemoval(TIRE_SET_ID, TireSetStatus.AWAITING, 20_500, 131_000)
                val removed = database.tireSetDao().getById(TIRE_SET_ID)
                assertEquals(TireSetStatus.AWAITING, removed?.status)
                assertEquals(20_500L, removed?.removedEpochDay)
                assertEquals(131_000, removed?.removedKm)
            }
        } finally {
            database.close()
        }
    }

    /** Creates the v1 database: every CREATE statement from schemas/.../1.json, one vehicle and one tire row. */
    private fun createV1Database() {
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
            // The tire_sets table exactly as v1 knew it — no removal columns.
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `tire_sets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `brand` TEXT NOT NULL, `model` TEXT, `size` TEXT, " +
                    "`season` TEXT NOT NULL, `status` TEXT NOT NULL, `installedEpochDay` INTEGER, " +
                    "`installedKm` INTEGER, `notes` TEXT, " +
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
            it.execSQL("CREATE INDEX IF NOT EXISTS `index_insurances_vehicleId` ON `insurances` (`vehicleId`)")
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
                "INSERT INTO `tire_sets` (`id`, `vehicleId`, `brand`, `season`, `status`, `installedEpochDay`, " +
                    "`installedKm`) VALUES ($TIRE_SET_ID, 1, 'Nokian', 'WINTER', 'INSTALLED', 19900, 100000)",
            )
            it.version = 1
        }
    }

    private companion object {
        const val DB_NAME = "migration-1-to-2-test.db"
        const val TIRE_SET_ID = 1L
    }
}
