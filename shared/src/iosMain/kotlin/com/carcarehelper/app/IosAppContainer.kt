package com.carcarehelper.app

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.TodoItemRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import kotlinx.coroutines.Dispatchers

/**
 * iOS counterpart of the Android `AppContainer` (manual DI, no framework):
 * holds the Room database and the repositories the SwiftUI screens consume
 * through `SharedKt.createIosAppContainer`. Constructed by
 * [createIosAppContainer]; never built by hand.
 *
 * @param databasePath absolute path of the database file, e.g. inside the
 *   app's Application Support directory. The bundled driver passes the string
 *   straight to the SQLite engine, so a bare name would resolve against the
 *   process working directory — Swift must resolve the real container path.
 *   The file itself is created on first open; the PARENT DIRECTORY must
 *   already exist.
 */
class IosAppContainer(
    private val database: CarCareDatabase,
) {
    val vehicleRepository = VehicleRepository(database.vehicleDao())
    val odometerRepository = OdometerRepository(database.odometerDao())
    val operationRepository = OperationRepository(database.operationDao())
    val partRepository = PartRepository(database.partDao())
    val plannedMaintenanceRepository = PlannedMaintenanceRepository(database.plannedMaintenanceDao())
    val servicePresetRepository = ServicePresetRepository(database.servicePresetDao())
    val insuranceRepository = InsuranceRepository(database.insuranceDao())
    val oilRepository = OilRepository(database.oilCheckDao, database.oilReminderDao)
    val tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao())
    val attachmentRepository = AttachmentRepository(database.attachmentDao())
    val todoItemRepository = TodoItemRepository(database.todoItemDao)

    /**
     * Closes the database. Swift must call this before the app container is
     * discarded — and, in the upcoming restore flow, BEFORE swapping the
     * database file: Room may hold pooled open connections, and writing a new
     * carcare.db under a live reader would race. After [close], a fresh
     * container (and file path) must be built; the old one is unusable.
     */
    fun close() {
        database.close()
    }
}

/**
 * Builds the iOS database on the [BundledSQLiteDriver] (docs/ios-port.md §4):
 * one SQLite engine compiled into the app instead of the platform's, so the
 * database file is binary-compatible with the Android build's framework
 * SQLite — zip backups restore across both platforms literally.
 *
 * All migrations are registered MANDATORILY. The iOS database file is
 * never created fresh in the wild: users restore carcare.db from backups of
 * any schema version made on the Android app (or earlier iOS state), and
 * Room must migrate each of them up to the current version. Without an entry
 * Room throws on open ("A migration from X to Y was required but not
 * found") — a deliberate crash: the alternative, `fallbackToDestructiveMigration`,
 * would silently wipe the user's entire service history. Every migration here
 * is the same object the Android app runs, so the path is identical on both
 * platforms.
 *
 * @param databasePath absolute path of the database file (see
 *   [IosAppContainer]).
 */
fun createIosAppContainer(databasePath: String): IosAppContainer {
    val database =
        Room.databaseBuilder<CarCareDatabase>(name = databasePath)
            .addMigrations(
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
            .setDriver(BundledSQLiteDriver())
            // Background query context for Room's suspending queries and flow
            // invalidations, matching the Android app's off-main behavior.
            // Dispatchers.Default, NOT Dispatchers.IO: in coroutines 1.11.0
            // the native actual of Dispatchers declares IO as an INTERNAL
            // member that shadows the public extension, so `Dispatchers.IO`
            // is unreachable from non-coroutines-module code on iOS targets
            // (compiler-verified). Default is the standard multiplatform
            // background pool — the pool behind it is the same worker pool
            // Dispatchers.IO would carve its views from on native.
            .setQueryCoroutineContext(Dispatchers.Default)
            .build()
    return IosAppContainer(database)
}
