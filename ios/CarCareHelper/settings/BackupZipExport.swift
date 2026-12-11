import Foundation
import Shared

/// Assembles the full Android-parity backup zip — the iOS port of
/// Android's `BackupManager.buildContents` (backup/BackupManager.kt):
/// manifest + 12 per-entity CSV tables + `database/carcare.db` + one entry
/// per attachment row. The row fetch order, entry order, entry names and the
/// CSV dialect are byte-compatible with the Android export (the CSVs are
/// written through the same commonMain `CsvExporter`), so an iOS backup
/// restores on Android and vice versa. The archive itself is packed by the
/// commonMain `ZipBackupWriter` over the K/N `IosZipSink`.
///
/// The reads run against the FRESH container handed in by the view model —
/// the successor built after the export's clean close — mirroring Android,
/// which reads its rows after the database copy has been taken. Attachment
/// bytes are read from `<filesDirectory>/<fileName>` (the row's verbatim
/// filesDir-relative path doubles as the zip entry name); on-disk files
/// without a row are not picked up, and rows whose file is missing are
/// skipped — Android's orphan semantics exactly.
enum BackupZipExport {
    // MARK: - Entry names (mirror of BackupManager's private companion)

    private static let vehiclesCsv = "vehicles.csv"
    private static let operationsCsv = "operations.csv"
    private static let partsCsv = "parts.csv"
    private static let tireSetsCsv = "tiresets.csv"
    private static let tireSetEventsCsv = "tire-set-events.csv"
    private static let insurancesCsv = "insurances.csv"
    private static let odometerCsv = "odometer.csv"
    private static let operationItemsCsv = "operation-items.csv"
    private static let plannedMaintenanceCsv = "planned-maintenance.csv"
    private static let servicePresetsCsv = "service-presets.csv"
    private static let oilChecksCsv = "oil-checks.csv"
    private static let oilRemindersCsv = "oil-reminders.csv"

    // MARK: - File name

    /// `CarCareHelper-backup-YYYY-MM-DD.zip` — [BackupPolicy.fileNameFor]
    /// for the local day in [timeZone] (the shared object is the single
    /// source of the format, so the name cannot drift from Android's).
    static func backupFileName(
        now: Date = Date(),
        timeZone: TimeZone = .current,
    ) -> String {
        let epochDay = Int32(ImportFormatters.todayEpochDay(now: now, timeZone: timeZone))
        let localDate = Kotlinx_datetimeLocalDate.companion.fromEpochDays(epochDays: epochDay)
        return BackupPolicy.shared.fileNameFor(date: localDate)
    }

    // MARK: - Assembly

    /// Packs the whole backup under [fileName] into [directory] and returns
    /// the staged zip's URL. Throws on any repository, staging or I/O
    /// failure; nothing is left half-written (the sink lands the file in one
    /// write, overwriting a same-named leftover).
    static func assemble(
        from dependencies: AppDependencies,
        stagedDatabase: URL,
        filesDirectory: URL,
        into directory: URL,
        now: Date = Date(),
        timeZone: TimeZone = .current,
    ) async throws -> URL {
        let createdAtEpochMillis = Int64((now.timeIntervalSince1970 * 1000).rounded())
        let contents = try await contents(
            from: dependencies,
            stagedDatabasePath: stagedDatabase.path,
            filesDirectory: filesDirectory,
        )
        // One timestamp for the manifest AND every entry's DOS date/time —
        // the sink derives its headers from the same instant.
        let sink = IosZipSink(createdAtEpochMillis: createdAtEpochMillis)
        ZipBackupWriter.shared.write(sink: sink, contents: contents, createdAtEpochMillis: createdAtEpochMillis)
        let fileManager = FileManager.default
        try fileManager.createDirectory(at: directory, withIntermediateDirectories: true)
        let destination = directory.appendingPathComponent(
            backupFileName(now: now, timeZone: timeZone),
            isDirectory: false,
        )
        guard sink.writeTo(path: destination.path) else {
            throw CocoaError(.fileWriteUnknown, userInfo: [NSFilePathErrorKey: destination.path])
        }
        return destination
    }

    /// The entry list in Android's exact order: the 12 CSVs (Android's
    /// `buildContents` order), then the database file, then the attachments.
    /// Plain lists first: the CSV builders below run non-suspending closures
    /// (the documented shape of BackupManager.buildContents).
    private static func contents(
        from dependencies: AppDependencies,
        stagedDatabasePath: String,
        filesDirectory: URL,
    ) async throws -> [NamedContent] {
        let vehicles = try await dependencies.vehicleRepository.getAll()
        let operations = try await dependencies.operationRepository.getAll()
        let operationItems = try await dependencies.operationRepository.getAllItems()
        let parts = try await dependencies.partRepository.getAll()
        let tireSets = try await dependencies.tireSetRepository.getAll()
        let tireSetEvents = try await dependencies.tireSetRepository.getAllEvents()
        let insurances = try await dependencies.insuranceRepository.getAll()
        let odometerEntries = try await dependencies.odometerRepository.getAll()
        let plannedMaintenance = try await dependencies.plannedMaintenanceRepository.getAll()
        let servicePresets = try await dependencies.servicePresetRepository.getAll()
        // The oil rows map inline (no entity → row drift): the file sits at
        // the same mapping cost as Android's inline OilCheckRow build.
        let oilChecks = try await dependencies.oilRepository.getAllChecks()
        let oilReminders = try await dependencies.oilRepository.getAllReminders()
        let attachments = try await dependencies.attachmentRepository.getAll()

        var contents = [
            csvEntry(vehiclesCsv) { CsvExporter.shared.writeVehicles(vehicles: vehicleRows(vehicles), out: $0) },
            csvEntry(operationsCsv) { CsvExporter.shared.writeOperations(operations: operationRows(operations), out: $0) },
            csvEntry(partsCsv) { CsvExporter.shared.writeParts(parts: partRows(parts), out: $0) },
            csvEntry(tireSetsCsv) { CsvExporter.shared.writeTireSets(tireSets: tireSetRows(tireSets), out: $0) },
            csvEntry(tireSetEventsCsv) { CsvTireSetEvents.shared.write(events: tireSetEventRows(tireSetEvents), out: $0) },
            csvEntry(insurancesCsv) { CsvExporter.shared.writeInsurances(insurances: insuranceRows(insurances), out: $0) },
            csvEntry(odometerCsv) { CsvExporter.shared.writeOdometerEntries(entries: odometerRows(odometerEntries), out: $0) },
            csvEntry(operationItemsCsv) { CsvExporter.shared.writeOperationItems(items: operationItemRows(operationItems), out: $0) },
            csvEntry(plannedMaintenanceCsv) {
                CsvExporter.shared.writePlannedMaintenance(items: plannedMaintenanceRows(plannedMaintenance), out: $0)
            },
            csvEntry(servicePresetsCsv) {
                CsvExporter.shared.writeServicePresets(presets: servicePresetRows(servicePresets), out: $0)
            },
            csvEntry(oilChecksCsv) { CsvOilChecks.shared.write(checks: oilCheckRows(oilChecks), out: $0) },
            csvEntry(oilRemindersCsv) { CsvOilReminders.shared.write(reminders: oilReminderRows(oilReminders), out: $0) },
        ]
        // `database/carcare.db` — the staged copy's bytes are read lazily,
        // inside Kotlin, so the multi-megabyte payload never crosses the
        // Swift bridge.
        contents.append(NamedContent(name: BackupZipFormat.shared.DATABASE_ENTRY, open: {
            IosZipFiles.shared.readFileBytes(path: stagedDatabasePath) ?? KotlinByteArray(size: 0)
        }))
        contents.append(contentsOf: attachmentEntries(attachments, filesDirectory: filesDirectory))
        return contents
    }

    /** Attachment rows own the truth; missing files are skipped (orphans). */
    private static func attachmentEntries(
        _ attachments: [AttachmentEntity],
        filesDirectory: URL,
    ) -> [NamedContent] {
        let fileManager = FileManager.default
        var entries: [NamedContent] = []
        for attachment in attachments {
            let file = filesDirectory.appendingPathComponent(attachment.fileName, isDirectory: false)
            var isDirectory: ObjCBool = false
            let isFile = fileManager.fileExists(atPath: file.path, isDirectory: &isDirectory) && !isDirectory.boolValue
            guard isFile else { continue }
            entries.append(NamedContent(name: attachment.fileName, open: {
                IosZipFiles.shared.readFileBytes(path: file.path) ?? KotlinByteArray(size: 0)
            }))
        }
        return entries
    }

    /// One CSV entry: the rows are written through the shared writers into a
    /// buffer once, up front (Android's `csvContent`), and the entry's lazy
    /// open just hands the bytes over.
    private static func csvEntry(
        _ name: String,
        write: (CsvTextBuffer) -> Void,
    ) -> NamedContent {
        let buffer = CsvTextBuffer()
        write(buffer)
        return NamedContent(name: name, open: { KotlinBridge.bytes(from: buffer.textData) })
    }

    // MARK: - Entity → row mapping (the Android toRow extensions)

    private static func vehicleRows(_ vehicles: [VehicleEntity]) -> [VehicleRow] {
        vehicles.map { vehicle in
            VehicleRow(
                id: vehicle.id,
                name: vehicle.name,
                make: vehicle.make,
                model: vehicle.model,
                year: vehicle.year,
                vin: vehicle.vin,
                stsNumber: vehicle.stsNumber,
                createdAtEpochDay: vehicle.createdAtEpochDay,
            )
        }
    }

    private static func operationRows(_ operations: [OperationEntity]) -> [OperationRow] {
        operations.map { operation in
            OperationRow(
                id: operation.id,
                vehicleId: operation.vehicleId,
                epochDay: operation.epochDay,
                odometerKm: operation.odometerKm,
                category: operation.category.name,
                title: operation.title,
                details: operation.details,
                partsCost: operation.partsCost,
                laborCost: operation.laborCost,
                totalCost: operation.totalCost,
                place: operation.place,
                comment: operation.comment,
            )
        }
    }

    private static func operationItemRows(_ items: [OperationItemEntity]) -> [OperationItemRow] {
        items.map { item in
            OperationItemRow(
                id: item.id,
                operationId: item.operationId,
                kind: item.kind.name,
                name: item.name,
                cost: item.cost,
                sortOrder: item.sortOrder,
            )
        }
    }

    private static func partRows(_ parts: [PartEntity]) -> [PartRow] {
        parts.map { part in
            PartRow(
                id: part.id,
                vehicleId: part.vehicleId,
                name: part.name,
                tag: part.tag,
                installedEpochDay: part.installedEpochDay,
                installedKm: part.installedKm,
                intervalKm: part.intervalKm,
                intervalMonths: part.intervalMonths,
                status: part.status.name,
                operationId: part.operationId,
                notes: part.notes,
                removedEpochDay: part.removedEpochDay,
                removedKm: part.removedKm,
            )
        }
    }

    private static func tireSetRows(_ tireSets: [TireSetEntity]) -> [TireSetRow] {
        tireSets.map { set in
            TireSetRow(
                id: set.id,
                vehicleId: set.vehicleId,
                brand: set.brand,
                model: set.model,
                size: set.size,
                season: set.season.name,
                status: set.status.name,
                installedEpochDay: set.installedEpochDay,
                installedKm: set.installedKm,
                removedEpochDay: set.removedEpochDay,
                removedKm: set.removedKm,
                notes: set.notes,
            )
        }
    }

    private static func tireSetEventRows(_ events: [TireSetEventEntity]) -> [TireSetEventRow] {
        events.map { event in
            TireSetEventRow(
                id: event.id,
                tireSetId: event.tireSetId,
                epochDay: event.epochDay,
                installed: event.installed,
                km: event.km,
            )
        }
    }

    private static func insuranceRows(_ insurances: [InsuranceEntity]) -> [InsuranceRow] {
        insurances.map { insurance in
            InsuranceRow(
                id: insurance.id,
                vehicleId: insurance.vehicleId,
                type: insurance.type.name,
                customTypeLabel: insurance.customTypeLabel,
                insurer: insurance.insurer,
                policyNumber: insurance.policyNumber,
                startEpochDay: insurance.startEpochDay,
                endEpochDay: insurance.endEpochDay,
                cost: insurance.cost,
                notes: insurance.notes,
            )
        }
    }

    private static func odometerRows(_ entries: [OdometerEntryEntity]) -> [OdometerEntryRow] {
        entries.map { entry in
            OdometerEntryRow(
                vehicleId: entry.vehicleId,
                epochDay: entry.epochDay,
                km: entry.km,
                note: entry.note,
            )
        }
    }

    private static func plannedMaintenanceRows(_ items: [PlannedMaintenanceEntity]) -> [PlannedMaintenanceRow] {
        items.map { item in
            PlannedMaintenanceRow(
                id: item.id,
                vehicleId: item.vehicleId,
                presetId: item.presetId,
                title: item.title,
                dueEpochDay: item.dueEpochDay,
                dueKm: item.dueKm,
                status: item.status.name,
                notes: item.notes,
            )
        }
    }

    private static func servicePresetRows(_ presets: [ServicePresetEntity]) -> [ServicePresetRow] {
        presets.map { preset in
            ServicePresetRow(
                id: preset.id,
                name: preset.name,
                contact: preset.contact,
                address: preset.address,
                typicalWork: preset.typicalWork,
                mapsUrl: preset.mapsUrl,
            )
        }
    }

    private static func oilCheckRows(_ checks: [OilCheckEntity]) -> [OilCheckRow] {
        checks.map { check in
            OilCheckRow(
                id: check.id,
                vehicleId: check.vehicleId,
                epochDay: check.epochDay,
                odometerKm: check.odometerKm,
                levelPercent: check.levelPercent,
            )
        }
    }

    private static func oilReminderRows(_ reminders: [OilReminderEntity]) -> [OilReminderRow] {
        reminders.map { reminder in
            OilReminderRow(
                vehicleId: reminder.vehicleId,
                intervalDays: reminder.intervalDays,
                intervalKm: reminder.intervalKm,
            )
        }
    }
}

/// The Kotlin `CsvWriter` fun interface over an in-memory string list —
/// the OutputStreamWriter adapter of Android's `BackupManager.csvContent`.
private final class CsvTextBuffer: CsvWriter {
    private var lines: [String] = []

    func write(text: String) {
        lines.append(text)
    }

    var textData: Data {
        lines.joined().data(using: .utf8) ?? Data()
    }
}
