package com.carcarehelper.app.backup

import android.content.Context
import com.carcarehelper.app.core.backup.BackupPolicy
import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.data.db.RoomDatabaseBackup
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.OperationItemEntity
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetEventEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.export.CsvExporter
import com.carcarehelper.app.data.export.CsvOilChecks
import com.carcarehelper.app.data.export.CsvOilReminders
import com.carcarehelper.app.data.export.CsvTireSetEvents
import com.carcarehelper.app.data.export.CsvWriter
import com.carcarehelper.app.data.export.InsuranceRow
import com.carcarehelper.app.data.export.JvmZipSink
import com.carcarehelper.app.data.export.NamedContent
import com.carcarehelper.app.data.export.OdometerEntryRow
import com.carcarehelper.app.data.export.OilCheckRow
import com.carcarehelper.app.data.export.OilReminderRow
import com.carcarehelper.app.data.export.OperationItemRow
import com.carcarehelper.app.data.export.OperationRow
import com.carcarehelper.app.data.export.PartRow
import com.carcarehelper.app.data.export.PlannedMaintenanceRow
import com.carcarehelper.app.data.export.ServicePresetRow
import com.carcarehelper.app.data.export.TireSetEventRow
import com.carcarehelper.app.data.export.TireSetRow
import com.carcarehelper.app.data.export.VehicleRow
import com.carcarehelper.app.data.export.ZipBackupWriter
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStreamWriter
import java.time.LocalDate

/** Outcome of a [BackupManager.runBackup] call. */
sealed class BackupResult {
    data class Success(
        val fileName: String,
    ) : BackupResult()

    data object NoFolderConfigured : BackupResult()

    data class Error(
        val message: String,
    ) : BackupResult()
}

/**
 * Repositories the backup enumerates, grouped to keep [BackupManagerDeps]
 * small. Every entity table has exactly one CSV in the backup zip.
 */
data class BackupDataSources(
    val vehicles: VehicleRepository,
    val operations: OperationRepository,
    val odometer: OdometerRepository,
    val parts: PartRepository,
    val tireSets: TireSetRepository,
    val insurances: InsuranceRepository,
    val plannedMaintenance: PlannedMaintenanceRepository,
    val servicePresets: ServicePresetRepository,
    val attachments: AttachmentRepository,
    val oil: OilRepository,
)

/** Collaborators [BackupManager] needs, grouped so tests can inject doubles. */
class BackupManagerDeps(
    val dataSources: BackupDataSources,
    val settingsStore: BackupSettingsStore,
    val databaseBackup: RoomDatabaseBackup,
    val documentsWriterFactory: (treeUri: String) -> DocumentsWriter,
)

/** Settings store + runner bundled for UI wiring (the Settings ViewModel). */
class BackupController(
    val settingsStore: BackupSettingsStore,
    val manager: BackupManager,
)

/**
 * Builds the full backup zip (the §10 export format: manifest + per-entity
 * CSVs + the Room database file + attachments), writes it through
 * [DocumentsWriter] into the user-picked folder under the name
 * [BackupPolicy.fileNameFor] for today (overwriting a same-named document —
 * plain SAF create would suffix "(1)"), rotates stale backup files out and
 * records the run in the settings store. Cloud sync is the Drive app's job;
 * this code never touches the network (no INTERNET permission, §10a).
 */
class BackupManager(
    private val context: Context,
    private val deps: BackupManagerDeps,
) {
    /**
     * Never throws: failures come back as [BackupResult.Error] and are
     * persisted as the store's lastError (the auto-run on app start must not
     * crash startup).
     */
    suspend fun runBackup(today: LocalDate = LocalDate.now()): BackupResult =
        withContext(Dispatchers.IO) {
            val treeUri = deps.settingsStore.treeUri() ?: return@withContext BackupResult.NoFolderConfigured
            try {
                runBackupTo(treeUri, today)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val message = e.message ?: e.javaClass.simpleName
                deps.settingsStore.setLastError(message)
                BackupResult.Error(message)
            }
        }

    private suspend fun runBackupTo(
        treeUri: String,
        today: LocalDate,
    ): BackupResult {
        val fileName = BackupPolicy.fileNameFor(today.toKdx())
        val snapshotDir = File(context.cacheDir, SNAPSHOT_DIR)
        try {
            // The db copy is taken first (after a WAL checkpoint) so the zip
            // streams one consistent snapshot of the database.
            val databaseCopy = deps.databaseBackup.copyDatabaseFile(snapshotDir)
            val contents = buildContents(databaseCopy)
            val writer = deps.documentsWriterFactory(treeUri)
            writer.overwriteOrCreate(fileName, ZIP_MIME_TYPE) { output ->
                ZipBackupWriter.write(JvmZipSink(output), contents, System.currentTimeMillis())
            }
            rotateStaleBackups(writer, fileName)
            deps.settingsStore.setLastBackup(System.currentTimeMillis(), fileName)
            deps.settingsStore.setLastError(null)
            return BackupResult.Success(fileName)
        } finally {
            snapshotDir.deleteRecursively()
        }
    }

    /** After a fresh backup every OTHER backup file in the folder is stale. */
    private fun rotateStaleBackups(
        writer: DocumentsWriter,
        freshFileName: String,
    ) {
        val stale = BackupPolicy.staleFilesAfter(writer.listNames(), freshFileName)
        for (name in stale) {
            // Best-effort: the fresh backup is already safe when a delete fails.
            runCatching { writer.delete(name) }
        }
    }

    private suspend fun buildContents(databaseCopy: File?): List<NamedContent> {
        val sources = deps.dataSources
        // Plain lists first: the csv builder below runs non-suspending lambdas.
        val vehicles = sources.vehicles.getAll().map(VehicleEntity::toRow)
        val operations = sources.operations.getAll().map(OperationEntity::toRow)
        val operationItems = sources.operations.getAllItems().map(OperationItemEntity::toRow)
        val parts = sources.parts.getAll().map(PartEntity::toRow)
        val tireSets = sources.tireSets.getAll().map(TireSetEntity::toRow)
        val tireSetEvents = sources.tireSets.getAllEvents().map(TireSetEventEntity::toRow)
        val insurances = sources.insurances.getAll().map(InsuranceEntity::toRow)
        val odometerEntries = sources.odometer.getAll().map(OdometerEntryEntity::toRow)
        val plannedMaintenance = sources.plannedMaintenance.getAll().map(PlannedMaintenanceEntity::toRow)
        val servicePresets = sources.servicePresets.getAll().map(ServicePresetEntity::toRow)
        // The oil check row maps inline (no toRow extension): the file sits
        // at detekt's function budget as it is.
        val oilChecks =
            sources.oil.getAllChecks().map { check ->
                OilCheckRow(
                    id = check.id,
                    vehicleId = check.vehicleId,
                    epochDay = check.epochDay,
                    odometerKm = check.odometerKm,
                    levelPercent = check.levelPercent,
                )
            }
        val oilReminders =
            sources.oil.getAllReminders().map { reminder ->
                OilReminderRow(
                    vehicleId = reminder.vehicleId,
                    intervalDays = reminder.intervalDays,
                    intervalKm = reminder.intervalKm,
                )
            }
        val attachments = sources.attachments.getAll()

        val contents =
            mutableListOf(
                csvContent(VEHICLES_CSV) { out -> CsvExporter.writeVehicles(vehicles, out) },
                csvContent(OPERATIONS_CSV) { out -> CsvExporter.writeOperations(operations, out) },
                csvContent(PARTS_CSV) { out -> CsvExporter.writeParts(parts, out) },
                csvContent(TIRE_SETS_CSV) { out -> CsvExporter.writeTireSets(tireSets, out) },
                csvContent(TIRE_SET_EVENTS_CSV) { out -> CsvTireSetEvents.write(tireSetEvents, out) },
                csvContent(INSURANCES_CSV) { out -> CsvExporter.writeInsurances(insurances, out) },
                csvContent(ODOMETER_CSV) { out -> CsvExporter.writeOdometerEntries(odometerEntries, out) },
                csvContent(OPERATION_ITEMS_CSV) { out -> CsvExporter.writeOperationItems(operationItems, out) },
                csvContent(PLANNED_MAINTENANCE_CSV) { out ->
                    CsvExporter.writePlannedMaintenance(plannedMaintenance, out)
                },
                csvContent(SERVICE_PRESETS_CSV) { out -> CsvExporter.writeServicePresets(servicePresets, out) },
                csvContent(OIL_CHECKS_CSV) { out -> CsvOilChecks.write(oilChecks, out) },
                csvContent(OIL_REMINDERS_CSV) { out -> CsvOilReminders.write(oilReminders, out) },
            )
        databaseCopy?.let { copy ->
            contents += NamedContent("$DATABASE_DIR/${copy.name}") { copy.readBytes() }
        }
        // Attachment rows own the truth: their relative paths under filesDir
        // double as zip entry names, orphan files on disk are not picked up.
        attachments.forEach { attachment ->
            val file = File(context.filesDir, attachment.fileName)
            if (file.isFile) {
                contents += NamedContent(attachment.fileName) { file.readBytes() }
            }
        }
        return contents
    }

    private fun csvContent(
        name: String,
        write: (CsvWriter) -> Unit,
    ): NamedContent {
        val bytes =
            ByteArrayOutputStream().use { out ->
                OutputStreamWriter(out, Charsets.UTF_8).use { writer -> write(CsvWriter(writer::write)) }
                out.toByteArray()
            }
        return NamedContent(name) { bytes }
    }

    private companion object {
        const val SNAPSHOT_DIR = "backup-snapshot"
        const val ZIP_MIME_TYPE = "application/zip"
        const val VEHICLES_CSV = "vehicles.csv"
        const val OPERATIONS_CSV = "operations.csv"
        const val PARTS_CSV = "parts.csv"
        const val TIRE_SETS_CSV = "tiresets.csv"
        const val TIRE_SET_EVENTS_CSV = "tire-set-events.csv"
        const val INSURANCES_CSV = "insurances.csv"
        const val ODOMETER_CSV = "odometer.csv"
        const val OPERATION_ITEMS_CSV = "operation-items.csv"
        const val PLANNED_MAINTENANCE_CSV = "planned-maintenance.csv"
        const val SERVICE_PRESETS_CSV = "service-presets.csv"
        const val OIL_CHECKS_CSV = "oil-checks.csv"
        const val OIL_REMINDERS_CSV = "oil-reminders.csv"
        const val DATABASE_DIR = "database"
    }
}

private fun VehicleEntity.toRow() =
    VehicleRow(
        id = id,
        name = name,
        make = make,
        model = model,
        year = year,
        vin = vin,
        stsNumber = stsNumber,
        createdAtEpochDay = createdAtEpochDay,
    )

private fun OperationEntity.toRow() =
    OperationRow(
        id = id,
        vehicleId = vehicleId,
        epochDay = epochDay,
        odometerKm = odometerKm,
        category = category.name,
        title = title,
        details = details,
        partsCost = partsCost,
        laborCost = laborCost,
        totalCost = totalCost,
        place = place,
        comment = comment,
    )

private fun OperationItemEntity.toRow() =
    OperationItemRow(
        id = id,
        operationId = operationId,
        kind = kind.name,
        name = name,
        cost = cost,
        sortOrder = sortOrder,
    )

private fun PartEntity.toRow() =
    PartRow(
        id = id,
        vehicleId = vehicleId,
        name = name,
        tag = tag,
        installedEpochDay = installedEpochDay,
        installedKm = installedKm,
        intervalKm = intervalKm,
        intervalMonths = intervalMonths,
        status = status.name,
        operationId = operationId,
        notes = notes,
        removedEpochDay = removedEpochDay,
        removedKm = removedKm,
    )

private fun TireSetEntity.toRow() =
    TireSetRow(
        id = id,
        vehicleId = vehicleId,
        brand = brand,
        model = model,
        size = size,
        season = season.name,
        status = status.name,
        installedEpochDay = installedEpochDay,
        installedKm = installedKm,
        removedEpochDay = removedEpochDay,
        removedKm = removedKm,
        notes = notes,
    )

private fun TireSetEventEntity.toRow() =
    TireSetEventRow(
        id = id,
        tireSetId = tireSetId,
        epochDay = epochDay,
        installed = installed,
        km = km,
    )

private fun InsuranceEntity.toRow() =
    InsuranceRow(
        id = id,
        vehicleId = vehicleId,
        type = type.name,
        customTypeLabel = customTypeLabel,
        insurer = insurer,
        policyNumber = policyNumber,
        startEpochDay = startEpochDay,
        endEpochDay = endEpochDay,
        cost = cost,
        notes = notes,
    )

private fun OdometerEntryEntity.toRow() =
    OdometerEntryRow(
        vehicleId = vehicleId,
        epochDay = epochDay,
        km = km,
        note = note,
    )

private fun PlannedMaintenanceEntity.toRow() =
    PlannedMaintenanceRow(
        id = id,
        vehicleId = vehicleId,
        presetId = presetId,
        title = title,
        dueEpochDay = dueEpochDay,
        dueKm = dueKm,
        status = status.name,
        notes = notes,
    )

private fun ServicePresetEntity.toRow() =
    ServicePresetRow(
        id = id,
        name = name,
        contact = contact,
        address = address,
        typicalWork = typicalWork,
        mapsUrl = mapsUrl,
    )
