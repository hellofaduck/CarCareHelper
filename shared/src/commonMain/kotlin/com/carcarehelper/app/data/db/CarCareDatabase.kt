package com.carcarehelper.app.data.db

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import com.carcarehelper.app.data.db.dao.AttachmentDao
import com.carcarehelper.app.data.db.dao.InsuranceDao
import com.carcarehelper.app.data.db.dao.OdometerDao
import com.carcarehelper.app.data.db.dao.OilCheckDao
import com.carcarehelper.app.data.db.dao.OilReminderDao
import com.carcarehelper.app.data.db.dao.OperationDao
import com.carcarehelper.app.data.db.dao.PartDao
import com.carcarehelper.app.data.db.dao.PlannedMaintenanceDao
import com.carcarehelper.app.data.db.dao.ServicePresetDao
import com.carcarehelper.app.data.db.dao.TireSetDao
import com.carcarehelper.app.data.db.dao.TireSetEventDao
import com.carcarehelper.app.data.db.dao.TodoItemDao
import com.carcarehelper.app.data.db.dao.VehicleDao
import com.carcarehelper.app.data.db.entity.AttachmentEntity
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.OilCheckEntity
import com.carcarehelper.app.data.db.entity.OilReminderEntity
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.OperationItemEntity
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetEventEntity
import com.carcarehelper.app.data.db.entity.TodoItemEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity

/**
 * Room database for the app, version 11.
 *
 * Enum columns (categories, statuses, seasons) rely on Room's built-in
 * enum-to-name conversion: values are stored as TEXT with the enum constant
 * name, so no TypeConverters are registered here. Schemas are exported to
 * shared/schemas via the androidx.room Gradle plugin (schemaDirectory) in
 * shared/build.gradle.kts.
 */
@Database(
    entities = [
        VehicleEntity::class,
        OdometerEntryEntity::class,
        OperationEntity::class,
        OperationItemEntity::class,
        PartEntity::class,
        TireSetEntity::class,
        TireSetEventEntity::class,
        InsuranceEntity::class,
        ServicePresetEntity::class,
        PlannedMaintenanceEntity::class,
        AttachmentEntity::class,
        OilCheckEntity::class,
        OilReminderEntity::class,
        TodoItemEntity::class,
    ],
    version = 11,
    exportSchema = true,
)
@ConstructedBy(CarCareDatabaseConstructor::class)
abstract class CarCareDatabase : RoomDatabase() {
    abstract fun vehicleDao(): VehicleDao

    abstract fun odometerDao(): OdometerDao

    abstract fun operationDao(): OperationDao

    abstract fun partDao(): PartDao

    abstract fun tireSetDao(): TireSetDao

    abstract fun tireSetEventDao(): TireSetEventDao

    abstract fun insuranceDao(): InsuranceDao

    abstract fun servicePresetDao(): ServicePresetDao

    abstract fun plannedMaintenanceDao(): PlannedMaintenanceDao

    abstract fun attachmentDao(): AttachmentDao

    // These DAOs are vals, not funs: the accessor list was about to blow
    // detekt's per-class function budget, and Room accepts properties just
    // as well as parameterless functions.
    abstract val oilCheckDao: OilCheckDao

    abstract val oilReminderDao: OilReminderDao

    abstract val todoItemDao: TodoItemDao

    companion object {
        /**
         * v1 → v2: tire sets learn when they came off the car. Two nullable
         * columns on `tire_sets` (camelCase, like every Room column here —
         * see the exported schemas); both default to NULL for existing rows,
         * which keeps the pre-v2 mileage derivation working as a fallback.
         */
        val MIGRATION_1_2: Migration =
            object : Migration(1, 2) {
                override fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE `tire_sets` ADD COLUMN `removedEpochDay` INTEGER")
                    connection.execSQL("ALTER TABLE `tire_sets` ADD COLUMN `removedKm` INTEGER")
                }
            }

        /**
         * v2 → v3: the optional per-operation "works and parts" table. Fresh
         * CREATE only — no existing table changes, and pre-v3 rows simply have
         * no item rows (the aggregate cost columns keep working on their own).
         * Column names are camelCase like every Room column here; the DDL must
         * match schemas/.../3.json exactly or Room's post-migration validation
         * throws.
         */
        val MIGRATION_2_3: Migration =
            object : Migration(2, 3) {
                override fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
                        "CREATE TABLE IF NOT EXISTS `operation_items` " +
                            "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`operationId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                            "`cost` INTEGER, `sortOrder` INTEGER NOT NULL, " +
                            "FOREIGN KEY(`operationId`) REFERENCES `operations`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    connection.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_operation_items_operationId` " +
                            "ON `operation_items` (`operationId`)",
                    )
                }
            }

        /**
         * v3 → v4: tire sets get a history table (`tire_set_events`, one row
         * per install/removal) and parts learn when they came off the car.
         * The history is backfilled from each set's row: its install point
         * becomes one "installed" event, its removal point — when present —
         * one "removed" event. A set that lived through several seasons in
         * the old app only ever kept its latest span, so that is all v3 data
         * can offer; the MyCar import writes the full history on re-import.
         * Column names are camelCase like every Room column here; the DDL
         * must match schemas/.../4.json exactly or Room's post-migration
         * validation throws.
         */
        val MIGRATION_3_4: Migration =
            object : Migration(3, 4) {
                override fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
                        "CREATE TABLE IF NOT EXISTS `tire_set_events` (" +
                            "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `tireSetId` INTEGER NOT NULL, " +
                            "`epochDay` INTEGER NOT NULL, `installed` INTEGER NOT NULL, `km` INTEGER, " +
                            "FOREIGN KEY(`tireSetId`) REFERENCES `tire_sets`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    connection.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_tire_set_events_tireSetId` " +
                            "ON `tire_set_events` (`tireSetId`)",
                    )
                    // Installs first, then removals: for one set the install
                    // event keeps the lower id, so a same-day swap still
                    // reads install → removal in id order.
                    connection.execSQL(
                        "INSERT INTO `tire_set_events` (`tireSetId`, `epochDay`, `installed`, `km`) " +
                            "SELECT `id`, `installedEpochDay`, 1, `installedKm` FROM `tire_sets` " +
                            "WHERE `installedEpochDay` IS NOT NULL",
                    )
                    connection.execSQL(
                        "INSERT INTO `tire_set_events` (`tireSetId`, `epochDay`, `installed`, `km`) " +
                            "SELECT `id`, `removedEpochDay`, 0, `removedKm` FROM `tire_sets` " +
                            "WHERE `removedEpochDay` IS NOT NULL",
                    )
                    connection.execSQL("ALTER TABLE `parts` ADD COLUMN `removedEpochDay` INTEGER")
                    connection.execSQL("ALTER TABLE `parts` ADD COLUMN `removedKm` INTEGER")
                }
            }

        /**
         * v4 → v5: oil level tracking. Two fresh tables, no existing data
         * changes: `oil_checks` (one row per recorded «проверить уровень
         * масла») and `oil_reminder` (the per-vehicle reminder interval; no
         * row = reminder off, so nothing is backfilled — the reminder starts
         * counting only from the first check the user records). Column names
         * are camelCase like every Room column here; the DDL must match
         * schemas/.../5.json exactly or Room's post-migration
         * validation throws.
         */
        val MIGRATION_4_5: Migration =
            object : Migration(4, 5) {
                override fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
                        "CREATE TABLE IF NOT EXISTS `oil_checks` (" +
                            "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `vehicleId` INTEGER NOT NULL, " +
                            "`epochDay` INTEGER NOT NULL, `odometerKm` INTEGER, `levelPercent` INTEGER NOT NULL, " +
                            "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    connection.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_oil_checks_vehicleId` ON `oil_checks` (`vehicleId`)",
                    )
                    connection.execSQL(
                        "CREATE TABLE IF NOT EXISTS `oil_reminder` (" +
                            "`vehicleId` INTEGER NOT NULL, `intervalDays` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`vehicleId`), " +
                            "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                }
            }

        /**
         * v5 → v6: the «часть ТО» flag on consumables and the «ТО» event type
         * on timeline operations. Two boolean columns defaulting to 0 (false)
         * for every existing row — the flags only describe behavior from this
         * version on. Column names are camelCase like every Room column
         * here; the DDL must match schemas/.../6.json exactly or Room's
         * post-migration validation throws.
         */
        val MIGRATION_5_6: Migration =
            object : Migration(5, 6) {
                override fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE `parts` ADD COLUMN `isRoutineService` INTEGER NOT NULL DEFAULT 0")
                    connection.execSQL("ALTER TABLE `operations` ADD COLUMN `isMaintenance` INTEGER NOT NULL DEFAULT 0")
                }
            }

        /**
         * v6 → v7: the services directory gains a maps link. One nullable
         * column — pre-existing presets read NULL. The DDL must match
         * schemas/.../7.json exactly or Room's post-migration validation
         * throws.
         */
        val MIGRATION_6_7: Migration =
            object : Migration(6, 7) {
                override fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE `service_presets` ADD COLUMN `mapsUrl` TEXT")
                }
            }

        /**
         * v7 → v8: the oil reminder learns to count by mileage as well as by
         * days. One nullable column — pre-existing rows read NULL ("not
         * tracked by km"), which is exactly how they behaved before: the
         * reminder counted time only. The DDL must match schemas/.../8.json
         * exactly or Room's post-migration validation throws.
         */
        val MIGRATION_7_8: Migration =
            object : Migration(7, 8) {
                override fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE `oil_reminder` ADD COLUMN `intervalKm` INTEGER")
                }
            }

        /**
         * v8 → v9: user-named insurance kinds. The `type` enum column and the
         * `customTypeLabel` column collapse into one free-form `typeName`
         * column (camelCase, like every Room column here): stock kinds keep
         * their stable ASCII ids (OSAGO/KASKO — the display layer localizes
         * them), every other kind keeps the user's own label. SQLite cannot
         * drop columns in place, so the table is rebuilt: new shape →
         * backfill → swap. The backfill mirrors the CSV/MyCar import mapping
         * exactly: OSAGO/KASKO stay as-is, everything else reads the old
         * label with NULL/blank collapsing to '' (the column is NOT NULL).
         * The DDL must match schemas/.../9.json exactly or Room's
         * post-migration validation throws.
         */
        val MIGRATION_8_9: Migration =
            object : Migration(8, 9) {
                override fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
                        "CREATE TABLE IF NOT EXISTS `insurances_new` " +
                            "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`vehicleId` INTEGER NOT NULL, `typeName` TEXT NOT NULL, `insurer` TEXT, " +
                            "`policyNumber` TEXT, `startEpochDay` INTEGER, `endEpochDay` INTEGER NOT NULL, " +
                            "`cost` INTEGER, `notes` TEXT, " +
                            "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    connection.execSQL(
                        "INSERT INTO `insurances_new` " +
                            "(`id`, `vehicleId`, `typeName`, `insurer`, `policyNumber`, " +
                            "`startEpochDay`, `endEpochDay`, `cost`, `notes`) " +
                            "SELECT `id`, `vehicleId`, " +
                            "CASE `type` WHEN 'OSAGO' THEN 'OSAGO' WHEN 'KASKO' THEN 'KASKO' " +
                            "ELSE COALESCE(`customTypeLabel`, '') END, " +
                            "`insurer`, `policyNumber`, `startEpochDay`, `endEpochDay`, `cost`, `notes` " +
                            "FROM `insurances`",
                    )
                    connection.execSQL("DROP TABLE `insurances`")
                    connection.execSQL("ALTER TABLE `insurances_new` RENAME TO `insurances`")
                    connection.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_insurances_vehicleId` ON `insurances` (`vehicleId`)",
                    )
                }
            }

        /**
         * v9 → v10: the routine-service («ТО» / «часть ТО») mechanism is gone —
         * the flag columns leave both tables: `operations.isMaintenance` and
         * `parts.isRoutineService`. SQLite's ALTER TABLE cannot drop a column
         * on every engine this app ships on (framework SQLite predates
         * DROP COLUMN below API 34), so both tables are rebuilt: create the
         * new shape, copy the rows over, drop the old table, rename.
         *
         * `operations` is the parent of `operation_items` (ON DELETE CASCADE),
         * and SQLite's DROP TABLE runs an implicit DELETE that fires FK
         * actions while enforcement is on — dropping the parent first would
         * cascade-delete every item row. So the item rows are staged FK-free
         * first, `operation_items` is dropped, then the parent rebuild runs
         * with no child left to cascade into, and the child comes back
         * against the rebuilt parent. Nothing references `parts`, which drops
         * plainly. The DDL must match schemas/.../10.json exactly or Room's
         * post-migration validation throws.
         */
        val MIGRATION_9_10: Migration =
            object : Migration(9, 10) {
                override fun migrate(connection: SQLiteConnection) {
                    // Staging copy of the item rows — deliberately WITHOUT a
                    // foreign key: a live child of the original parent would be
                    // cascade-emptied by the parent's implicit-delete-on-drop.
                    connection.execSQL(
                        "CREATE TABLE IF NOT EXISTS `_new_operation_items` " +
                            "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`operationId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                            "`cost` INTEGER, `sortOrder` INTEGER NOT NULL)",
                    )
                    connection.execSQL(
                        "INSERT INTO `_new_operation_items` " +
                            "(`id`, `operationId`, `kind`, `name`, `cost`, `sortOrder`) " +
                            "SELECT `id`, `operationId`, `kind`, `name`, `cost`, `sortOrder` " +
                            "FROM `operation_items`",
                    )
                    connection.execSQL("DROP TABLE `operation_items`")
                    // The v10 operations shape: everything but isMaintenance.
                    connection.execSQL(
                        "CREATE TABLE IF NOT EXISTS `_new_operations` " +
                            "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`vehicleId` INTEGER NOT NULL, `epochDay` INTEGER NOT NULL, " +
                            "`odometerKm` INTEGER, `category` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                            "`details` TEXT, `partsCost` INTEGER, `laborCost` INTEGER, " +
                            "`totalCost` INTEGER, `place` TEXT, `comment` TEXT, " +
                            "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    connection.execSQL(
                        "INSERT INTO `_new_operations` " +
                            "(`id`, `vehicleId`, `epochDay`, `odometerKm`, `category`, `title`, " +
                            "`details`, `partsCost`, `laborCost`, `totalCost`, `place`, `comment`) " +
                            "SELECT `id`, `vehicleId`, `epochDay`, `odometerKm`, `category`, `title`, " +
                            "`details`, `partsCost`, `laborCost`, `totalCost`, `place`, `comment` " +
                            "FROM `operations`",
                    )
                    connection.execSQL("DROP TABLE `operations`")
                    connection.execSQL("ALTER TABLE `_new_operations` RENAME TO `operations`")
                    connection.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_operations_vehicleId` ON `operations` (`vehicleId`)",
                    )
                    // The child returns, now referencing the rebuilt parent.
                    connection.execSQL(
                        "CREATE TABLE IF NOT EXISTS `operation_items` " +
                            "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`operationId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                            "`cost` INTEGER, `sortOrder` INTEGER NOT NULL, " +
                            "FOREIGN KEY(`operationId`) REFERENCES `operations`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    connection.execSQL(
                        "INSERT INTO `operation_items` " +
                            "(`id`, `operationId`, `kind`, `name`, `cost`, `sortOrder`) " +
                            "SELECT `id`, `operationId`, `kind`, `name`, `cost`, `sortOrder` " +
                            "FROM `_new_operation_items`",
                    )
                    connection.execSQL("DROP TABLE `_new_operation_items`")
                    connection.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_operation_items_operationId` " +
                            "ON `operation_items` (`operationId`)",
                    )
                    // `parts` has no child tables: the plain rebuild is safe.
                    connection.execSQL(
                        "CREATE TABLE IF NOT EXISTS `_new_parts` " +
                            "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`vehicleId` INTEGER NOT NULL, `name` TEXT NOT NULL, `tag` TEXT, " +
                            "`installedEpochDay` INTEGER NOT NULL, `installedKm` INTEGER, " +
                            "`intervalKm` INTEGER, `intervalMonths` INTEGER, `status` TEXT NOT NULL, " +
                            "`removedEpochDay` INTEGER, `removedKm` INTEGER, `operationId` INTEGER, " +
                            "`notes` TEXT, " +
                            "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    connection.execSQL(
                        "INSERT INTO `_new_parts` " +
                            "(`id`, `vehicleId`, `name`, `tag`, `installedEpochDay`, `installedKm`, " +
                            "`intervalKm`, `intervalMonths`, `status`, `removedEpochDay`, " +
                            "`removedKm`, `operationId`, `notes`) " +
                            "SELECT `id`, `vehicleId`, `name`, `tag`, `installedEpochDay`, `installedKm`, " +
                            "`intervalKm`, `intervalMonths`, `status`, `removedEpochDay`, " +
                            "`removedKm`, `operationId`, `notes` " +
                            "FROM `parts`",
                    )
                    connection.execSQL("DROP TABLE `parts`")
                    connection.execSQL("ALTER TABLE `_new_parts` RENAME TO `parts`")
                    connection.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_parts_vehicleId` ON `parts` (`vehicleId`)",
                    )
                }
            }

        /**
         * v10 → v11: the personal to-do list (issue #39). One fresh table, no
         * existing-row changes: `todo_items` starts empty and plays by the
         * same rules as on a fresh install. Column names are camelCase like
         * every Room column here; the DDL must match schemas/.../11.json
         * exactly or Room's post-migration validation throws.
         */
        val MIGRATION_10_11: Migration =
            object : Migration(10, 11) {
                override fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
                        "CREATE TABLE IF NOT EXISTS `todo_items` " +
                            "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`vehicleId` INTEGER NOT NULL, `title` TEXT NOT NULL, `note` TEXT, " +
                            "`dueAtEpochDay` INTEGER, `remindBeforeMinutes` INTEGER, " +
                            "`completedAtEpochDay` INTEGER, `createdAtEpochDay` INTEGER NOT NULL, " +
                            "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    connection.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_todo_items_vehicleId` ON `todo_items` (`vehicleId`)",
                    )
                }
            }
    }
}

/**
 * Room-KMP requirement for non-Android targets ([ConstructedBy] on the
 * @Database class): Room's KSP processor generates the `actual` object that
 * instantiates CarCareDatabase_Impl there. Android does not use it — :app
 * builds the database through its own Room.databaseBuilder(...) flow.
 */
@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object CarCareDatabaseConstructor : RoomDatabaseConstructor<CarCareDatabase>

/**
 * The commonMain Migration override speaks the androidx.sqlite KMP API, whose
 * [SQLiteConnection] has no `execSQL` — statements are prepared and stepped
 * to completion instead. This extension keeps every migration body above
 * byte-identical to what shipped and ran against the Android driver (each
 * call site passes ONE statement, like the old SupportSQLiteDatabase.execSQL
 * contract required).
 */
private fun SQLiteConnection.execSQL(sql: String) {
    prepare(sql).use { it.step() }
}
