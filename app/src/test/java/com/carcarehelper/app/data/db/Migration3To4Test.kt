package com.carcarehelper.app.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.carcarehelper.app.data.db.entity.PartStatus
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Migration v3 → v4 against a real database file, same hand-rolled approach
 * as [Migration2To3Test] (no room-testing artifact): the v3 database is
 * created from the DDL of schemas/.../3.json, seeded and stamped as version
 * 3. Opening it through Room with the real migration must succeed — Room's
 * post-migration validation throws unless [CarCareDatabase.MIGRATION_3_4]
 * produces exactly the schema of 4.json — every tire set's recorded span
 * must reappear as install/remove events, and parts must survive without a
 * made-up removal date.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Migration3To4Test {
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
    fun migrates_backfillsTireHistory_andAddsPartRemovalColumns() {
        createV3Database()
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
                // A set that came off: its install, then its removal — in
                // this order, so the history reads as one closed cycle.
                val events = database.tireSetEventDao().getForTireSet(SWAPPED_SET_ID)
                assertEquals(listOf(true, false), events.map { event -> event.installed })
                assertEquals(listOf(19_900L, 20_100L), events.map { event -> event.epochDay })
                assertEquals(listOf(100_000, 131_000), events.map { event -> event.km })
                // A set on the car only has its install so far; a set that
                // was never mounted has no history at all.
                assertEquals(
                    listOf(true),
                    database.tireSetEventDao().getForTireSet(MOUNTED_SET_ID).map { it.installed },
                )
                assertEquals(3, database.tireSetEventDao().getAll().size)

                // Parts written before v4 carry no removal point: null, not a placeholder.
                val replaced = database.partDao().getById(REPLACED_PART_ID)
                assertEquals(PartStatus.REPLACED, replaced?.status)
                assertNull(replaced?.removedEpochDay)
                assertNull(replaced?.removedKm)
                // The new columns take a removal point from now on.
                database.partDao().markStatusAndRemoval(ACTIVE_PART_ID, PartStatus.REMOVED, 20_150L, 128_000)
                val removed = database.partDao().getById(ACTIVE_PART_ID)
                assertEquals(PartStatus.REMOVED, removed?.status)
                assertEquals(20_150L, removed?.removedEpochDay)
                assertEquals(128_000, removed?.removedKm)

                // The history belongs to its set: the set's delete cascades to it.
                database.vehicleDao().deleteById(VEHICLE_ID)
                assertEquals(0, database.tireSetEventDao().getAll().size)
            }
        } finally {
            database.close()
        }
    }

    /** Creates the v3 database: every CREATE statement from schemas/.../3.json, one car, three sets, two parts. */
    private fun createV3Database() {
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.use {
            V3_CREATE_STATEMENTS.forEach { statement -> it.execSQL(statement) }
            it.execSQL(
                "INSERT INTO `vehicles` (`id`, `name`, `make`, `model`, `createdAtEpochDay`) " +
                    "VALUES ($VEHICLE_ID, 'Daily', 'Toyota', 'Corolla', 18000)",
            )
            it.execSQL(
                "INSERT INTO `tire_sets` (`id`, `vehicleId`, `brand`, `season`, `status`, " +
                    "`installedEpochDay`, `installedKm`, `removedEpochDay`, `removedKm`) VALUES " +
                    "($SWAPPED_SET_ID, $VEHICLE_ID, 'Nokian', 'WINTER', 'AWAITING', 19900, 100000, 20100, 131000), " +
                    "($MOUNTED_SET_ID, $VEHICLE_ID, 'Michelin', 'SUMMER', 'INSTALLED', 20100, 131000, NULL, NULL), " +
                    "($SPARE_SET_ID, $VEHICLE_ID, 'Bridgestone', 'ALL_SEASON', 'AWAITING', NULL, NULL, NULL, NULL)",
            )
            it.execSQL(
                "INSERT INTO `parts` (`id`, `vehicleId`, `name`, `installedEpochDay`, " +
                    "`installedKm`, `status`) VALUES " +
                    "($ACTIVE_PART_ID, $VEHICLE_ID, 'Brake pads', 19500, 90000, 'ACTIVE'), " +
                    "($REPLACED_PART_ID, $VEHICLE_ID, 'Old oil', 19000, 80000, 'REPLACED')",
            )
            it.version = 3
        }
    }

    private companion object {
        const val DB_NAME = "migration-3-to-4-test.db"
        const val VEHICLE_ID = 1L
        const val SWAPPED_SET_ID = 1L
        const val MOUNTED_SET_ID = 2L
        const val SPARE_SET_ID = 3L
        const val ACTIVE_PART_ID = 1L
        const val REPLACED_PART_ID = 2L

        /** The DDL of schemas/.../3.json, table by table. */
        val V3_CREATE_STATEMENTS =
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
                    "`operationId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `name` TEXT NOT NULL, `cost` INTEGER, " +
                    "`sortOrder` INTEGER NOT NULL, FOREIGN KEY(`operationId`) REFERENCES `operations`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_operation_items_operationId` ON `operation_items` (`operationId`)",
                "CREATE TABLE IF NOT EXISTS `parts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `name` TEXT NOT NULL, `tag` TEXT, " +
                    "`installedEpochDay` INTEGER NOT NULL, `installedKm` INTEGER, `intervalKm` INTEGER, " +
                    "`intervalMonths` INTEGER, `status` TEXT NOT NULL, `operationId` INTEGER, `notes` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_parts_vehicleId` ON `parts` (`vehicleId`)",
                "CREATE TABLE IF NOT EXISTS `tire_sets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` INTEGER NOT NULL, `brand` TEXT NOT NULL, `model` TEXT, `size` TEXT, " +
                    "`season` TEXT NOT NULL, `status` TEXT NOT NULL, `installedEpochDay` INTEGER, " +
                    "`installedKm` INTEGER, `removedEpochDay` INTEGER, `removedKm` INTEGER, `notes` TEXT, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_tire_sets_vehicleId` ON `tire_sets` (`vehicleId`)",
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
            )
    }
}
