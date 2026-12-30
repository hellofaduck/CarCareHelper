package com.carcarehelper.app.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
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
 * Migration v6 → v7 against a real database file, same hand-rolled approach
 * as [Migration4To5Test] (no room-testing artifact): the v6 database is
 * created from the DDL of the previous schema (v5 shape plus the 5→6 flag
 * columns on `parts` and `operations` — that step does not touch
 * `service_presets`), seeded and stamped as version 6. Opening it through
 * Room with the real migration must succeed — Room's post-migration
 * validation throws unless [CarCareDatabase.MIGRATION_6_7] produces exactly
 * the v7 `service_presets` shape: pre-existing rows keep their data with
 * `mapsUrl` NULL, and the new column accepts writes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Migration6To7Test {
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
    fun migrates_addsMapsUrl_keepsV6Data() {
        createV6Database()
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
                // The preset from v6 survived with its fields; the new column
                // reads NULL for pre-existing rows.
                val survived = database.servicePresetDao().getById(PRESET_ID) ?: error("preset lost")
                assertEquals("Гараж на Садовой", survived.name)
                assertEquals("+7 900 000-00-00", survived.contact)
                assertEquals("ул. Садовая, 1", survived.address)
                assertNull(survived.mapsUrl)

                // The column accepts writes (the services tab's maps link).
                database.servicePresetDao().upsert(survived.copy(mapsUrl = "https://yandex.ru/maps/?pt=30.3,59.9"))
                assertEquals(
                    "https://yandex.ru/maps/?pt=30.3,59.9",
                    database.servicePresetDao().getById(PRESET_ID)?.mapsUrl,
                )

                // Older v6 data survived the migration untouched.
                assertNotNull(database.vehicleDao().getById(VEHICLE_ID))
            }
        } finally {
            database.close()
        }
    }

    /**
     * Creates the v6 database: every CREATE statement of the pre-7 schema
     * (the v5 DDL plus the 5→6 flag columns, `service_presets` WITHOUT the
     * mapsUrl column), one car, one preset — then stamps version 6.
     */
    private fun createV6Database() {
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.use {
            V6_CREATE_STATEMENTS.forEach { statement -> it.execSQL(statement) }
            it.execSQL(
                "INSERT INTO `vehicles` (`id`, `name`, `make`, `model`, `createdAtEpochDay`) " +
                    "VALUES ($VEHICLE_ID, 'Daily', 'Toyota', 'Corolla', 18000)",
            )
            it.execSQL(
                "INSERT INTO `service_presets` (`id`, `name`, `contact`, `address`, `typicalWork`) VALUES " +
                    "($PRESET_ID, 'Гараж на Садовой', '+7 900 000-00-00', 'ул. Садовая, 1', NULL)",
            )
            it.version = 6
        }
    }

    private companion object {
        const val DB_NAME = "migration-6-to-7-test.db"
        const val VEHICLE_ID = 1L
        const val PRESET_ID = 9L

        /** The DDL of the pre-7 (v6) schema, table by table. */
        val V6_CREATE_STATEMENTS =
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
                    "`vehicleId` INTEGER NOT NULL, `type` TEXT NOT NULL, `customTypeLabel` TEXT, `insurer` TEXT, " +
                    "`policyNumber` TEXT, `startEpochDay` INTEGER, `endEpochDay` INTEGER NOT NULL, " +
                    "`cost` INTEGER, `notes` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_insurances_vehicleId` ON `insurances` (`vehicleId`)",
                "CREATE TABLE IF NOT EXISTS `service_presets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`name` TEXT NOT NULL, `contact` TEXT, `address` TEXT, `typicalWork` TEXT)",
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
                    "`vehicleId` INTEGER NOT NULL, `intervalDays` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`vehicleId`), " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
    }
}
