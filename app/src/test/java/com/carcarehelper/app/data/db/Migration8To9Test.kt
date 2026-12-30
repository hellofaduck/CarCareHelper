package com.carcarehelper.app.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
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
import java.io.File

/**
 * Migration v8 → v9 against a real database file, same hand-rolled approach
 * as [Migration7To8Test] (no room-testing artifact): the v8 database is
 * created from the DDL of the previous schema (the v7 shape plus the
 * intervalKm column on `oil_reminder`), seeded and stamped as version 8.
 * Opening it through Room with the real migration must succeed — Room's
 * post-migration validation throws unless [CarCareDatabase.MIGRATION_8_9]
 * produces exactly the v9 `insurances` shape: the enum column and the custom
 * label collapse into `typeName`, stock ids survive as-is, custom labels
 * carry over (a NULL label becomes the empty string), and all other columns
 * keep their values.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Migration8To9Test {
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
    fun migrates_typeAndLabelCollapseIntoTypeName() {
        createV8Database()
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
                val survived = database.insuranceDao().getAll().sortedBy { it.id }
                assertEquals("all v8 policies survive", 4, survived.size)

                // Stock kinds keep their stable ASCII ids (the display layer
                // localizes them); custom carries the user label, a missing
                // label collapses to the empty string.
                assertEquals("OSAGO", survived[0].typeName)
                assertEquals("KASKO", survived[1].typeName)
                assertEquals("Touring", survived[2].typeName)
                assertEquals("", survived[3].typeName)
                // The rest of the row travels untouched.
                assertEquals("Ingosstrakh", survived[0].insurer)
                assertEquals(20_965L, survived[0].endEpochDay)
                assertEquals(20_600L, survived[0].startEpochDay)

                // A user-named policy writes fine on the new shape.
                database.insuranceDao().upsert(
                    InsuranceEntity(
                        vehicleId = VEHICLE_ID,
                        typeName = "Туристический",
                        endEpochDay = 21_000L,
                    ),
                )
                assertTrue(database.insuranceDao().getAll().any { it.typeName == "Туристический" })

                // Older v8 data survived the migration untouched.
                assertNotNull(database.vehicleDao().getById(VEHICLE_ID))
                assertNull(database.oilReminderDao.getForVehicle(VEHICLE_ID)?.intervalKm)
                val streamed = database.oilReminderDao.observeForVehicle(VEHICLE_ID).first()
                assertEquals(14, streamed?.intervalDays)
            }
        } finally {
            database.close()
        }
    }

    /**
     * Creates the v8 database: every CREATE statement of the pre-9 schema
     * (the v7 DDL plus the intervalKm column on `oil_reminder`, `insurances`
     * still with the `type` enum + `customTypeLabel` columns), one car, one
     * reminder config, four policies covering every backfill branch — then
     * stamps version 8.
     */
    private fun createV8Database() {
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.use {
            V8_CREATE_STATEMENTS.forEach { statement -> it.execSQL(statement) }
            it.execSQL(
                "INSERT INTO `vehicles` (`id`, `name`, `make`, `model`, `createdAtEpochDay`) " +
                    "VALUES ($VEHICLE_ID, 'Daily', 'Toyota', 'Corolla', 18000)",
            )
            it.execSQL(
                "INSERT INTO `oil_reminder` (`vehicleId`, `intervalDays`) VALUES ($VEHICLE_ID, 14)",
            )
            it.execSQL(
                "INSERT INTO `insurances` (`id`, `vehicleId`, `type`, `customTypeLabel`, `insurer`, " +
                    "`policyNumber`, `startEpochDay`, `endEpochDay`, `cost`, `notes`) VALUES " +
                    "(1, $VEHICLE_ID, 'OSAGO', NULL, 'Ingosstrakh', 'ХХХ 0001', 20600, 20965, 9500, NULL), " +
                    "(2, $VEHICLE_ID, 'KASKO', NULL, 'RENI', 'ХХХ 0002', 20600, 20966, NULL, NULL), " +
                    "(3, $VEHICLE_ID, 'CUSTOM', 'Touring', 'Allianz', NULL, NULL, 20967, NULL, NULL), " +
                    "(4, $VEHICLE_ID, 'CUSTOM', NULL, NULL, NULL, NULL, 20968, NULL, NULL)",
            )
            it.version = 8
        }
    }

    private companion object {
        const val DB_NAME = "migration-8-to-9-test.db"
        const val VEHICLE_ID = 1L

        /** The DDL of the pre-9 (v8) schema, table by table. */
        val V8_CREATE_STATEMENTS =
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
