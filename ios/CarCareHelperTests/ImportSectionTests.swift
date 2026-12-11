import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// Tests for the Settings "Data" section: the pure format-sniff/bytes/
/// epoch-day helpers, the catalog text assembly and the `ImportViewModel`
/// state machine backed by an isolated temporary Room database — including
/// a light import round trip per source (the thorough parser coverage lives
/// in shared commonTest). Mirrors Android's ImportSection/ImportPipeline
/// tests' intent.
@MainActor
struct ImportSectionTests {

    // MARK: - Fixtures

    /// Minimal legacy CSV export: the `Сервис` section, its header and one
    /// service row (a verbatim row of the anonymized shared fixture).
    private static let legacyCsv = """
    Сервис
    Дата;Пробег;Вид сервиса;Название;Виды работ и детали;Стоимость деталей;Стоимость работ;Сумма;Место;Комментарий
    11.03.2026 0:00;36786;Запчасть;Фильтр маслянный;Фильтр маслянный (1*0);;;0;Сервис А;
    """

    /// The same file with a header only — parses to an empty import.
    private static let emptyLegacyCsv = """
    Сервис
    Дата;Пробег;Вид сервиса;Название;Виды работ и детали;Стоимость деталей;Стоимость работ;Сумма;Место;Комментарий
    """

    /// Minimal MyCar JSON backup: one car, no events (a verbatim prefix of
    /// the anonymized shared fixture's shape).
    private static let myCarJson = """
    {"CarsData":[{"car":{"mark":"Volgoda","model":"Sigma"}}]}
    """

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-import-tests-\(UUID().uuidString)", isDirectory: true)
    }

    /// Writes [content] into a fresh file URL (plain, unscoped — the VM's
    /// security-scoped read handles both).
    private func writeFile(_ content: String, in root: URL) -> URL {
        let url = root.appendingPathComponent("picked-\(UUID().uuidString)", isDirectory: false)
        try! content
            .data(using: .utf8)!
            .write(to: url, options: .atomic)
        return url
    }

    /// A fresh isolated container + view model; returns the root dir for the
    /// caller's defer cleanup (the TimelineViewModelTests lifecycle pattern).
    /// The import model resolves its CSV target through a throwaway selection
    /// store (isolated defaults suite — never the app's real defaults).
    private func makeModel() -> (model: ImportViewModel, root: URL, dependencies: AppDependencies) {
        let root = makeTempDirectory()
        let dependencies = AppDependencies(
            databaseURL: root.appendingPathComponent("carcare.db", isDirectory: false),
        )
        let model = ImportViewModel(
            dependencies: dependencies,
            selection: SelectionStoreFixtures.ephemeral(),
        )
        return (model, root, dependencies)
    }

    // MARK: - Format sniff (Android looksLikeJson)

    @Test("sniff: JSON bodies are detected, with BOM and leading whitespace")
    func sniffDetectsJson() {
        for text in [
            Self.myCarJson,
            "\u{FEFF}" + Self.myCarJson,
            "\n\t " + Self.myCarJson,
            "{\"CarsData\":[]}",
        ] {
            #expect(ImportViewModel.looksLikeJson(Data(text.utf8)))
        }
    }

    @Test("sniff: CSV bodies and undecodable bytes are not JSON")
    func sniffRejectsNonJson() {
        #expect(!ImportViewModel.looksLikeJson(Data(Self.legacyCsv.utf8)))
        #expect(!ImportViewModel.looksLikeJson(Data("[]".utf8)))
        #expect(!ImportViewModel.looksLikeJson(Data([0xFF, 0xFE, 0x7B])))
    }

    // MARK: - Bytes bridge

    @Test("Data converts to KotlinByteArray element-wise")
    func kotlinBytesRoundTrip() {
        let bytes = ImportViewModel.kotlinBytes(from: Data([0x41, 0xFF, 0x00, 0x7B]))
        #expect(bytes.size == 4)
        #expect(bytes.get(index: 0) == 0x41)
        #expect(bytes.get(index: 1) == Int8(bitPattern: 0xFF))
        #expect(bytes.get(index: 2) == 0)
        #expect(bytes.get(index: 3) == 0x7B)
        #expect(ImportViewModel.kotlinBytes(from: Data()).size == 0)
    }

    // MARK: - Today epoch day (the Kotlin importer default)

    @Test("todayEpochDay mirrors LocalDate.todayIn(zone).toEpochDays")
    func todayEpochDayFollowsTheZone() {
        let zone = TimeZone(secondsFromGMT: 5 * 3600)!
        // 2024-03-05T14:00Z is 2024-03-05 19:00 in +05:00 — same local day.
        let noon = Date(timeIntervalSince1970: 1_709_642_400) // 2024-03-05T14:00Z
        #expect(ImportFormatters.todayEpochDay(now: noon, timeZone: zone) == 19_787)
        // 2024-03-05T20:00Z is already 2024-03-06 01:00 in +05:00 — rolls over.
        let late = Date(timeIntervalSince1970: 1_709_668_800) // 2024-03-05T20:00Z
        #expect(ImportFormatters.todayEpochDay(now: late, timeZone: zone) == 19_788)
        // UTC: both instants stay on 2024-03-05.
        let utc = TimeZone(identifier: "UTC")!
        #expect(ImportFormatters.todayEpochDay(now: noon, timeZone: utc) == 19_787)
        #expect(ImportFormatters.todayEpochDay(now: late, timeZone: utc) == 19_787)
    }

    // MARK: - Kotlin summary → Swift data mirror

    @Test("legacy summary converts to the value-type mirror")
    func legacySummaryConversion() {
        let summary = LegacyImportSummary(
            operations: 3,
            parts: 2,
            tireSets: 1,
            errors: [LegacyParseError(rowLineNumber: 7, section: "Сервис", reason: "Bad row")],
        )
        #expect(LegacyImportSummaryData(summary: summary) == LegacyImportSummaryData(
            operations: 3,
            parts: 2,
            tireSets: 1,
            errors: [.init(rowLineNumber: 7, section: "Сервис", reason: "Bad row")],
        ))
    }

    @Test("mycar summary converts to the value-type mirror")
    func myCarSummaryConversion() {
        let summary = MyCarImportSummary(
            vehicles: 2,
            operations: 5,
            operationItems: 7,
            odometerEntries: 11,
            parts: 3,
            tireSets: 4,
            insurances: 1,
            plannedItems: 6,
            skippedFuel: 8,
            skippedOther: 9,
            errors: [MyCarParseError(path: "CarsData[0].events[3]", reason: "Unknown event type")],
        )
        #expect(MyCarImportSummaryData(summary: summary) == MyCarImportSummaryData(
            vehicles: 2,
            operations: 5,
            operationItems: 7,
            odometerEntries: 11,
            parts: 3,
            tireSets: 4,
            insurances: 1,
            plannedItems: 6,
            skippedFuel: 8,
            skippedOther: 9,
            errors: [.init(path: "CarsData[0].events[3]", reason: "Unknown event type")],
        ))
    }

    // MARK: - Result text assembly (Android summaryLine/rerouteNote/errorLines)

    @Test("CSV summary line carries all four counts, not the raw key")
    func csvSummaryLine() {
        let line = ImportFormatters.summaryLine(for: .csv(
            summary: LegacyImportSummaryData(operations: 10, parts: 3, tireSets: 2, errors: [
                .init(rowLineNumber: 4, section: "Сервис", reason: "r"),
            ]),
            rerouted: false,
        ))
        for fragment in ["10", "3", "2", "1"] {
            #expect(line.contains(fragment), "missing \(fragment) in \(line)")
        }
        #expect(!line.contains("import_result_summary"))
    }

    @Test("MyCar summary line carries every count, not the raw key")
    func myCarSummaryLine() {
        let line = ImportFormatters.summaryLine(for: .myCarJson(
            summary: MyCarImportSummaryData(
                vehicles: 1,
                operations: 2,
                operationItems: 3,
                odometerEntries: 4,
                parts: 5,
                tireSets: 6,
                insurances: 7,
                plannedItems: 8,
                skippedFuel: 9,
                skippedOther: 10,
                errors: (1 ... 11).map { .init(path: "p\($0)", reason: "r") },
            ),
            rerouted: false,
        ))
        for fragment in ["1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11"] {
            #expect(line.contains(fragment), "missing \(fragment) in \(line)")
        }
        #expect(!line.contains("import_mycar_result_summary"))
    }

    @Test("reroute note appears only when the sniff swapped the pipeline")
    func rerouteNotePresence() {
        #expect(ImportFormatters.rerouteNote(for: .csv(summary: LegacyImportSummaryData(operations: 0, parts: 0, tireSets: 0), rerouted: false)) == nil)
        let swapped = ImportFormatters.rerouteNote(for: .csv(summary: LegacyImportSummaryData(operations: 0, parts: 0, tireSets: 0), rerouted: true))
        #expect(swapped != nil)
        #expect(!swapped!.contains("import_rerouted_to_csv"))

        #expect(ImportFormatters.rerouteNote(for: .myCarJson(summary: MyCarImportSummaryData(vehicles: 0), rerouted: false)) == nil)
        let jsonSwapped = ImportFormatters.rerouteNote(for: .myCarJson(summary: MyCarImportSummaryData(vehicles: 0), rerouted: true))
        #expect(jsonSwapped != nil)
        #expect(!jsonSwapped!.contains("import_rerouted_to_json"))
    }

    @Test("error lines carry row number, section and reason per source")
    func errorLineAssembly() {
        let csvLines = ImportFormatters.errorLines(for: .csv(
            summary: LegacyImportSummaryData(
                operations: 0,
                parts: 0,
                tireSets: 0,
                errors: [.init(rowLineNumber: 12, section: "Детали", reason: "bad km")],
            ),
            rerouted: false,
        ))
        #expect(csvLines.count == 1)
        for fragment in ["12", "Детали", "bad km"] {
            #expect(csvLines[0].contains(fragment), "missing \(fragment) in \(csvLines[0])")
        }
        #expect(!csvLines[0].contains("import_error_line"))

        let jsonLines = ImportFormatters.errorLines(for: .myCarJson(
            summary: MyCarImportSummaryData(
                vehicles: 0,
                errors: [.init(path: "CarsData[0].events[2]", reason: "Not a JSON object")],
            ),
            rerouted: false,
        ))
        #expect(jsonLines.count == 1)
        for fragment in ["CarsData[0].events[2]", "Not a JSON object"] {
            #expect(jsonLines[0].contains(fragment), "missing \(fragment) in \(jsonLines[0])")
        }
        #expect(!jsonLines[0].contains("import_mycar_error_line"))
    }

    @Test("error list toggle and cutoff lines mirror the Android dialog")
    func errorListToggleAndCutoff() {
        let collapsed = ImportFormatters.errorsToggleTitle(count: 8, expanded: false)
        let expanded = ImportFormatters.errorsToggleTitle(count: 8, expanded: true)
        #expect(collapsed != expanded)
        #expect(collapsed.contains("8"))
        #expect(!collapsed.contains("import_errors_show"))
        #expect(!expanded.contains("import_errors_hide"))

        let more = ImportFormatters.moreErrorsLine(for: 8)
        #expect(more.contains("3")) // 8 - maxErrorLines(5)
        #expect(!more.contains("import_errors_more"))
        #expect(ImportFormatters.maxErrorLines == 5)
    }

    @Test("tire swap template keeps the literal %s placeholder")
    func tireSwapTemplateKeepsPlaceholder() {
        let template = ImportFormatters.tireSwapTitleTemplate()
        #expect(template.contains("%s"))
        #expect(!template.contains("%1$@"))
    }

    @Test("created vehicle name resolves, not the raw key")
    func createdVehicleNameResolves() {
        let name = ImportFormatters.createdVehicleName()
        #expect(!name.isEmpty)
        #expect(!name.contains("import_created_vehicle_name"))
    }

    // MARK: - State machine (temporary Room database)

    @Test("CSV import on an empty garage creates the target car and keeps it")
    func csvImportCreatesAndKeepsTargetVehicle() async throws {
        let (model, root, dependencies) = makeModel()
        defer { try? FileManager.default.removeItem(at: root) }
        let url = writeFile(Self.legacyCsv, in: root)

        await model.importPickedFile(at: url, chosen: .csv)

        #expect(!model.running)
        #expect(!model.showsReadFailure)
        #expect(model.result == .csv(
            summary: LegacyImportSummaryData(operations: 1, parts: 0, tireSets: 0),
            rerouted: false,
        ))
        // The unnamed legacy export got a fresh car named per the catalog.
        let vehicles = try await dependencies.vehicleRepository.getAll()
        #expect(vehicles.count == 1)
        #expect(vehicles.first?.name == ImportFormatters.createdVehicleName())
        // The row landed in the created car.
        let operations = try await dependencies.operationRepository.getAll()
        #expect(operations.count == 1)
        #expect(operations.first?.vehicleId == vehicles.first?.id)
    }

    @Test("CSV import of an empty file on an empty garage removes the created car")
    func csvImportWithoutRowsRemovesCreatedVehicle() async throws {
        let (model, root, dependencies) = makeModel()
        defer { try? FileManager.default.removeItem(at: root) }
        let url = writeFile(Self.emptyLegacyCsv, in: root)

        await model.importPickedFile(at: url, chosen: .csv)

        // The run still finishes with a (zero) summary — but nothing was
        // imported, so the provisionally created car is gone again.
        #expect(!model.showsReadFailure)
        #expect(model.result == .csv(
            summary: LegacyImportSummaryData(operations: 0, parts: 0, tireSets: 0),
            rerouted: false,
        ))
        let vehicles = try await dependencies.vehicleRepository.getAll()
        #expect(vehicles.isEmpty)
    }

    @Test("CSV import targets the current (first) vehicle of a non-empty garage")
    func csvImportTargetsFirstVehicle() async throws {
        let (model, root, dependencies) = makeModel()
        defer { try? FileManager.default.removeItem(at: root) }
        let firstId = try await seedVehicle(in: dependencies, name: "Alpha")
        _ = try await seedVehicle(in: dependencies, name: "Beta")
        let url = writeFile(Self.legacyCsv, in: root)

        await model.importPickedFile(at: url, chosen: .csv)

        #expect(!model.showsReadFailure)
        // Landed in the first car (the Timeline-style current selection), not
        // in a fresh one, and Beta stays untouched.
        let vehicles = try await dependencies.vehicleRepository.getAll()
        #expect(vehicles.count == 2)
        let operations = try await dependencies.operationRepository.getAll()
        #expect(operations.count == 1)
        #expect(operations.first?.vehicleId == firstId)
    }

    @Test("a CSV pick of a JSON file reroutes through the MyCar pipeline")
    func csvPickOfJsonFileReroutes() async throws {
        let (model, root, dependencies) = makeModel()
        defer { try? FileManager.default.removeItem(at: root) }
        let url = writeFile(Self.myCarJson, in: root)

        await model.importPickedFile(at: url, chosen: .csv)

        // The sniff chose JSON — the sheet explains the swap; the backup's
        // own car was created (MyCar always creates its vehicles).
        #expect(!model.showsReadFailure)
        #expect(model.result == .myCarJson(
            summary: MyCarImportSummaryData(vehicles: 1),
            rerouted: true,
        ))
        let vehicles = try await dependencies.vehicleRepository.getAll()
        #expect(vehicles.count == 1)
        #expect(vehicles.first?.make == "Volgoda")
    }

    @Test("a MyCar pick of a CSV file reroutes through the legacy pipeline")
    func jsonPickOfCsvFileReroutes() async throws {
        let (model, root, _) = makeModel()
        defer { try? FileManager.default.removeItem(at: root) }
        let url = writeFile(Self.legacyCsv, in: root)

        await model.importPickedFile(at: url, chosen: .myCarJson)

        #expect(!model.showsReadFailure)
        #expect(model.result == .csv(
            summary: LegacyImportSummaryData(operations: 1, parts: 0, tireSets: 0),
            rerouted: true,
        ))
    }

    @Test("an unreadable file reports the read failure and keeps the idle state")
    func unreadableFileReportsReadFailure() async throws {
        let (model, root, _) = makeModel()
        defer { try? FileManager.default.removeItem(at: root) }
        let missing = root.appendingPathComponent("missing.csv", isDirectory: false)


        await model.importPickedFile(at: missing, chosen: .csv)

        #expect(model.showsReadFailure)
        #expect(model.result == nil)
        #expect(!model.running)
    }

    @Test("dismissResult clears the outcome")
    func dismissResultClears() async throws {
        let (model, root, _) = makeModel()
        defer { try? FileManager.default.removeItem(at: root) }
        let url = writeFile(Self.legacyCsv, in: root)

        await model.importPickedFile(at: url, chosen: .csv)
        #expect(model.result != nil)

        model.dismissResult()
        #expect(model.result == nil)
    }

    // MARK: - Helpers

    private func seedVehicle(
        in dependencies: AppDependencies,
        name: String,
    ) async throws -> Int64 {
        let id = try await dependencies.vehicleRepository.save(
            params: VehicleParams(
                id: 0,
                name: name,
                make: "",
                model: "",
                year: nil,
                vin: nil,
                stsNumber: nil,
                createdAtEpochDay: 20_000,
            ),
        )
        return id.int64Value
    }
}
