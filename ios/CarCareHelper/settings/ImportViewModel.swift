import Foundation
import Observation
import Shared

/// The two import sources the user picks between in the Data card — the Swift
/// mirror of Android's `ImportFormat` (ui/settings/SettingsViewModel.kt).
enum ImportFormat {
    case csv
    case myCarJson
}

/// Swift value-type mirror of Kotlin `LegacyImportSummary`
/// (data/import/LegacyImporter.kt): what the CSV import inserted plus the
/// skipped rows. Value semantics keep the import result Equatable and
/// testable — the Kotlin summary objects are plain reference data.
struct LegacyImportSummaryData: Equatable {
    let operations: Int32
    let parts: Int32
    let tireSets: Int32
    let errors: [LegacyErrorLine]

    struct LegacyErrorLine: Equatable {
        let rowLineNumber: Int32
        let section: String
        let reason: String
    }

    init(summary: LegacyImportSummary) {
        operations = summary.operations
        parts = summary.parts
        tireSets = summary.tireSets
        errors = summary.errors.map {
            LegacyErrorLine(
                rowLineNumber: $0.rowLineNumber,
                section: $0.section,
                reason: $0.reason,
            )
        }
    }

    init(
        operations: Int32,
        parts: Int32,
        tireSets: Int32,
        errors: [LegacyErrorLine] = [],
    ) {
        self.operations = operations
        self.parts = parts
        self.tireSets = tireSets
        self.errors = errors
    }
}

/// Swift value-type mirror of Kotlin `MyCarImportSummary`
/// (data/import/MyCarImporter.kt) — same rationale as LegacyImportSummaryData.
struct MyCarImportSummaryData: Equatable {
    let vehicles: Int32
    let operations: Int32
    let operationItems: Int32
    let odometerEntries: Int32
    let parts: Int32
    let tireSets: Int32
    let insurances: Int32
    let plannedItems: Int32
    /// Fuel events, dropped on purpose (fuel tracking is out of scope).
    let skippedFuel: Int32
    /// Undated insurances, unknown event types and Stock/Notes entries.
    let skippedOther: Int32
    let errors: [MyCarErrorLine]

    struct MyCarErrorLine: Equatable {
        let path: String
        let reason: String
    }

    init(summary: MyCarImportSummary) {
        vehicles = summary.vehicles
        operations = summary.operations
        operationItems = summary.operationItems
        odometerEntries = summary.odometerEntries
        parts = summary.parts
        tireSets = summary.tireSets
        insurances = summary.insurances
        plannedItems = summary.plannedItems
        skippedFuel = summary.skippedFuel
        skippedOther = summary.skippedOther
        errors = summary.errors.map { MyCarErrorLine(path: $0.path, reason: $0.reason) }
    }

    init(
        vehicles: Int32,
        operations: Int32 = 0,
        operationItems: Int32 = 0,
        odometerEntries: Int32 = 0,
        parts: Int32 = 0,
        tireSets: Int32 = 0,
        insurances: Int32 = 0,
        plannedItems: Int32 = 0,
        skippedFuel: Int32 = 0,
        skippedOther: Int32 = 0,
        errors: [MyCarErrorLine] = [],
    ) {
        self.vehicles = vehicles
        self.operations = operations
        self.operationItems = operationItems
        self.odometerEntries = odometerEntries
        self.parts = parts
        self.tireSets = tireSets
        self.insurances = insurances
        self.plannedItems = plannedItems
        self.skippedFuel = skippedFuel
        self.skippedOther = skippedOther
        self.errors = errors
    }
}

/// The outcome of one import run — the Swift mirror of Android's
/// `ImportResult` (SettingsViewModel.kt): the summary of whichever pipeline
/// ran, plus `rerouted` — true when the file was sniffed as the OTHER format
/// than the user chose and was imported accordingly (the result sheet
/// explains the swap).
enum ImportResult: Equatable {
    case csv(summary: LegacyImportSummaryData, rerouted: Bool)
    case myCarJson(summary: MyCarImportSummaryData, rerouted: Bool)
}

/// State machine of the Settings "Data" section (Android: the import half of
/// `SettingsViewModel` + the wired `ImportPipeline`, ui/settings/*.kt):
/// idle → running → result, with one-shot read failures surfaced as the
/// `import_read_failed` feedback (Android shows the same text in a snackbar).
///
/// Flow: the section hands over the picked file URL, this model reads it
/// security-scoped, sniffs the format (first non-whitespace character after
/// an optional BOM — a `{` means MyCar JSON) and runs the matching shared
/// importer. The chosen format stays authoritative: a sniffed swap only flips
/// the pipeline AND sets the rerouted flag on the result.
///
/// Vehicle targeting (mirrored from `ImportPipeline.importLegacyCsv`): the
/// legacy CSV describes one unnamed car, so it lands in the app's CURRENT
/// vehicle; when the garage is empty, a car named import_created_vehicle_name
/// is created for the data and removed again when the file turns out to hold
/// nothing to import. MyCar JSON always creates its own vehicles.
/// Android reads the app's current selection from the shared
/// VehicleSelectionStore; iOS now resolves through its own
/// `VehicleSelectionStore` — the SAME instance every tab selects through:
/// the stored id wins when its vehicle still exists in the garage read at
/// import time, an unset or stale id falls back to the first vehicle, and an
/// empty garage yields nil (the created-car path; Android:
/// `observeAll().first()` + `resolveSelection`).
@Observable
@MainActor
final class ImportViewModel {
    /// True while an import runs; the section disables the action button and
    /// labels it import_running (Android ImportUiState.running).
    private(set) var running = false
    /// The finished run's outcome; non-nil shows the result sheet
    /// (Android ImportUiState.result → dialog).
    private(set) var result: ImportResult?
    /// One-shot "could not read the file" flag (Android `ImportUiEvent.Failed`
    /// → import_read_failed snackbar); the section presents it as an alert.
    private(set) var showsReadFailure = false

    private let dependencies: AppDependencies
    /// The shared vehicle-selection store (the same instance every tab
    /// selects through) — the CSV import target resolves through it.
    private let selection: VehicleSelectionStore
    private let legacyImporter: LegacyImporter
    private let myCarImporter: MyCarImporter
    /// Localized name of the car created for a CSV import on an empty garage
    /// (Android `importedVehicleName`).
    private let createdVehicleName: () -> String

    init(
        dependencies: AppDependencies,
        selection: VehicleSelectionStore,
        // Supplies the localized «Tire swap: %s» template — the literal %s
        // placeholder survives formatting so the Kotlin mapper fills in the
        // set name (Android rememberDefaultImportPipeline:
        // stringResource(R.string.tire_service_title, "%s")).
        tireSwapTitle: @escaping () -> String = { ImportFormatters.tireSwapTitleTemplate() },
        createdVehicleName: @escaping () -> String = { ImportFormatters.createdVehicleName() },
    ) {
        self.dependencies = dependencies
        self.selection = selection
        legacyImporter = LegacyImporter(
            operationRepository: dependencies.operationRepository,
            partRepository: dependencies.partRepository,
            tireSetRepository: dependencies.tireSetRepository,
        )
        myCarImporter = MyCarImporter(
            repositories: MyCarImportRepositories(
                vehicleRepository: dependencies.vehicleRepository,
                odometerRepository: dependencies.odometerRepository,
                operationRepository: dependencies.operationRepository,
                partRepository: dependencies.partRepository,
                tireSetRepository: dependencies.tireSetRepository,
                insuranceRepository: dependencies.insuranceRepository,
                plannedMaintenanceRepository: dependencies.plannedMaintenanceRepository,
            ),
            tireSwapTitle: tireSwapTitle,
        )
        self.createdVehicleName = createdVehicleName
    }

    /// Closes the result sheet (Android dismissImportResult).
    func dismissResult() {
        result = nil
    }

    /// Clears the one-shot read-failure flag (the alert's dismissal).
    func acknowledgeReadFailure() {
        showsReadFailure = false
    }

    /// Raises the one-shot read-failure flag from the section — the picker
    /// itself failing to hand over a URL is a read failure too (Android:
    /// `openInputStream` returning null feeds the same Failed event).
    func reportReadFailure() {
        showsReadFailure = true
    }

    /// Imports the picked file — the mirror of `SettingsViewModel.importFile`
    /// + `runImport` (SettingsViewModel.kt). An unreadable file (or a pick
    /// while a run is in flight, the disabled button notwithstanding) reports
    /// the read failure instead of starting; a run that itself fails the same
    /// way leaves the previous result untouched.
    func importPickedFile(at url: URL, chosen: ImportFormat) async {
        if running {
            showsReadFailure = true
            return
        }
        guard let data = Self.readPickedFile(at: url) else {
            showsReadFailure = true
            return
        }
        running = true
        defer { running = false }
        switch await runImport(data: data, chosen: chosen) {
        case .done(let outcomeResult):
            result = outcomeResult
        case .failed:
            showsReadFailure = true
        }
    }

    /// Reads the whole (small) export security-scoped — the counterpart of
    /// Android's `contentResolver.openInputStream` + `readBytes` pair (the
    /// screen opens, the view model reads). Nil on any read failure.
    static func readPickedFile(at url: URL) -> Data? {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        return try? Data(contentsOf: url)
    }

    /// Internal result of one import run, before it lands in `result`
    /// (Android ImportOutcome).
    private enum ImportOutcome {
        case done(ImportResult)
        case failed
    }

    /// Sniffs the format and runs one pipeline (Android `runImport`): a file
    /// that clearly starts with `{` runs through the MyCar JSON importer (and
    /// vice versa), with the rerouted flag telling the sheet to explain it.
    private func runImport(data: Data, chosen: ImportFormat) async -> ImportOutcome {
        let bytes = Self.kotlinBytes(from: data)
        if Self.looksLikeJson(data) {
            guard let summary = await importMyCarJson(bytes: bytes) else { return .failed }
            return .done(.myCarJson(summary: MyCarImportSummaryData(summary: summary), rerouted: chosen != .myCarJson))
        }
        let vehicleId = await resolveImportTargetVehicleId()
        guard let summary = await importLegacyCsv(bytes: bytes, vehicleId: vehicleId) else {
            return .failed
        }
        return .done(.csv(summary: LegacyImportSummaryData(summary: summary), rerouted: chosen != .csv))
    }

    /// The legacy CSV import (ImportPipeline.importLegacyCsv). A nil
    /// `vehicleId` means the garage is empty: a car is created for the data
    /// and removed again when the file turns out to contain nothing to
    /// import. NOT atomic by design — a crash mid-import leaves the earlier
    /// rows in place, same as on Android.
    private func importLegacyCsv(bytes: KotlinByteArray, vehicleId: Int64?) async -> LegacyImportSummary? {
        if let vehicleId {
            return try? await legacyImporter.import(input: bytes, vehicleId: vehicleId)
        }
        guard let createdId = await createImportTargetVehicle() else { return nil }
        let summary = try? await legacyImporter.import(input: bytes, vehicleId: createdId)
        let nothingImported = summary.map {
            $0.operations == 0 && $0.parts == 0 && $0.tireSets == 0
        } ?? true
        if nothingImported {
            try? await dependencies.vehicleRepository.deleteById(id: createdId)
        }
        return summary
    }

    /// The MyCar JSON import (ImportPipeline.importMyCarJson) — creates its
    /// own vehicles and child rows. The Kotlin default parameter
    /// (`createdAtEpochDay = today`) is not exported to Swift, so today's
    /// epoch day is supplied explicitly. Android's post-import
    /// `onImported` hook re-schedules reminders; the iOS port has no
    /// reminder scheduler yet, so there is nothing to hook.
    private func importMyCarJson(bytes: KotlinByteArray) async -> MyCarImportSummary? {
        try? await myCarImporter.import(
            input: bytes,
            createdAtEpochDay: ImportFormatters.todayEpochDay(),
        )
    }

    /// The import target for a CSV pick — the app's current car as resolved
    /// through the shared store against the garage read AT IMPORT TIME (the
    /// stored id wins while valid, stale/unset falls back to the first
    /// vehicle), nil when the garage is empty (the doc comment on the class
    /// explains how this mirrors Android's `resolveSelection`).
    private func resolveImportTargetVehicleId() async -> Int64? {
        let vehicles = (try? await dependencies.vehicleRepository.getAll()) ?? []
        return selection.resolve(vehicles: vehicles)?.id
    }

    /// Creates the car a CSV import lands in on an empty garage
    /// (ImportPipeline.createImportTargetVehicle); its id is the insert row id.
    private func createImportTargetVehicle() async -> Int64? {
        let saved = try? await dependencies.vehicleRepository.save(
            params: VehicleParams(
                id: 0,
                name: createdVehicleName(),
                make: "",
                model: "",
                year: nil,
                vin: nil,
                stsNumber: nil,
                createdAtEpochDay: ImportFormatters.todayEpochDay(),
            ),
        )
        return saved?.int64Value
    }

    /// Data → KotlinByteArray element-wise (no bridge conversion exists in
    /// the framework; `set(index:value:)` takes plain Int8 values). Import
    /// files are tens to hundreds of KB, so the loop is negligible.
    static func kotlinBytes(from data: Data) -> KotlinByteArray {
        let bytes = KotlinByteArray(size: Int32(data.count))
        for (index, byte) in data.enumerated() {
            bytes.set(index: Int32(index), value: Int8(bitPattern: byte))
        }
        return bytes
    }

    /// Format sniff — the exact Android rule (`looksLikeJson`,
    /// SettingsViewModel.kt): the first non-whitespace character after an
    /// optional BOM is `{`. Undecodable bytes are treated as not-JSON (the
    /// CSV parser then reports its own errors), matching Kotlin's
    /// lossy decode outcome for the same inputs.
    static func looksLikeJson(_ data: Data) -> Bool {
        guard let text = String(data: data, encoding: .utf8) else { return false }
        var rest = text[...]
        if rest.hasPrefix("\u{FEFF}") {
            rest = rest.dropFirst()
        }
        return rest.drop(while: \.isWhitespace).hasPrefix("{")
    }
}

/// Catalog-driven text assembly for the Data section (the
/// `PartsFormatters.format`-style resolution: the catalog keys carry iOS
/// `%N$@`/`%N$ld` specifiers, so `String(format:)` is safe — gen-xcstrings
/// conversion). Mirrors the text rules of Android's ImportSection.kt.
enum ImportFormatters {
    /// How many error lines the sheet lists before the "+N more" cutoff
    /// (Android MAX_ERROR_LINES).
    static let maxErrorLines = 5

    /// The one-line import summary of whichever pipeline ran
    /// (Android `summaryLine`).
    static func summaryLine(for result: ImportResult) -> String {
        switch result {
        case let .csv(summary, _):
            format(
                "import_result_summary",
                Int(summary.operations),
                Int(summary.parts),
                Int(summary.tireSets),
                Int(summary.errors.count),
            )
        case let .myCarJson(summary, _):
            format(
                "import_mycar_result_summary",
                Int(summary.vehicles),
                Int(summary.operations),
                Int(summary.operationItems),
                Int(summary.odometerEntries),
                Int(summary.parts),
                Int(summary.tireSets),
                Int(summary.insurances),
                Int(summary.plannedItems),
                Int(summary.skippedFuel),
                Int(summary.skippedOther),
                Int(summary.errors.count),
            )
        }
    }

    /// The safety-net note shown when the sniffed format differed from what
    /// the user chose — the file was still imported, with the other pipeline
    /// (Android `rerouteNote`). Nil when the choice matched the sniff.
    static func rerouteNote(for result: ImportResult) -> String? {
        switch result {
        case let .myCarJson(_, rerouted):
            rerouted ? localized("import_rerouted_to_json") : nil
        case let .csv(_, rerouted):
            rerouted ? localized("import_rerouted_to_csv") : nil
        }
    }

    /// One line per skipped row (Android `errorLines`).
    static func errorLines(for result: ImportResult) -> [String] {
        switch result {
        case let .csv(summary, _):
            summary.errors.map {
                format("import_error_line", Int($0.rowLineNumber), $0.section, $0.reason)
            }
        case let .myCarJson(summary, _):
            summary.errors.map { format("import_mycar_error_line", $0.path, $0.reason) }
        }
    }

    /// Show/hide-more toggle label of the error list (Android ErrorList).
    static func errorsToggleTitle(count: Int, expanded: Bool) -> String {
        expanded ? localized("import_errors_hide") : format("import_errors_show", count)
    }

    /// The "+N more" line under the listed cutoff (Android ErrorList).
    static func moreErrorsLine(for count: Int) -> String {
        format("import_errors_more", count - maxErrorLines)
    }

    /// The name of the car created for a CSV import on an empty garage
    /// (Android `importedVehicleName`).
    static func createdVehicleName() -> String {
        localized("import_created_vehicle_name")
    }

    /// The «Tire swap: %1$@» pattern with a literal «%s» in place of the set
    /// name — Android `stringResource(R.string.tire_service_title, "%s")`:
    /// the placeholder survives formatting so the Kotlin tire-swap mapper
    /// fills in the set name later.
    static func tireSwapTitleTemplate() -> String {
        format("tire_service_title", "%s")
    }

    /// Today's epoch day in the device's default time zone — the Swift mirror
    /// of the Kotlin importer default
    /// `Clock.System.todayIn(TimeZone.currentSystemDefault()).toEpochDays()`.
    static func todayEpochDay(now: Date = Date(), timeZone: TimeZone = .current) -> Int64 {
        let offset = timeZone.secondsFromGMT(for: now)
        return Int64(((now.timeIntervalSince1970 + Double(offset)) / 86_400).rounded(.down))
    }

    /// A formatted catalog string (plain `%N$@`/`%N$ld` values).
    static func format(
        _ key: String,
        _ arguments: CVarArg...,
    ) -> String {
        String(format: NSLocalizedString(key, comment: ""), arguments: arguments)
    }

    /// A plain catalog string.
    static func localized(_ key: String) -> String {
        NSLocalizedString(key, comment: "")
    }
}
