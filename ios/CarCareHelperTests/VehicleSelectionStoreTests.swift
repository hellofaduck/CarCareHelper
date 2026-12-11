import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// Fixtures shared by every test that constructs a tab view model (each
/// constructor takes the selection store). Every call returns a store on its
/// OWN uniquely-named UserDefaults suite: Swift Testing runs tests in
/// parallel, so any shared defaults state would race — a per-store suite
/// cannot.
@MainActor
enum SelectionStoreFixtures {
    /// A throwaway store for model-lifecycle tests that never inspect the
    /// persistence itself. The suite is intentionally not removed here (each
    /// of the ~24 call sites would need its own defer): a leftover suite
    /// plist stays confined to the test runner's sandbox and carries at most
    /// one id. Use `storeAndSuite` when a test asserts persistence.
    static func ephemeral() -> VehicleSelectionStore {
        storeAndSuite().store
    }

    /// A store plus its suite name, so the caller can remove the persistent
    /// domain in a defer.
    static func storeAndSuite() -> (store: VehicleSelectionStore, suiteName: String) {
        let suiteName = "cch-selection-tests-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        return (VehicleSelectionStore(defaults: defaults), suiteName)
    }
}

/// Tests for the shared vehicle-selection store (`VehicleSelectionStore`) —
/// the Swift counterpart of Android's `VehicleSelectionStore` +
/// `resolveSelection`: persistence round trips on an injected UserDefaults
/// suite, the stored-wins / first-fallback / empty-nil resolution, the
/// cross-tab convergence of two view models sharing ONE store over a real
/// temporary Room database (including the delete-heal write-back), and the
/// CSV import target resolution (stored id wins over getAll-first, a stale
/// id falls back, an empty garage still creates the target car). Mirrors the
/// intent of Android's selection-store semantics at the scope iOS implements.
@MainActor
struct VehicleSelectionStoreTests {

    // MARK: - Fixtures

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-selection-tests-\(UUID().uuidString)", isDirectory: true)
    }

    /// Direct entity for the pure `resolve` tests (no database involved).
    private func vehicle(_ id: Int64, _ name: String) -> VehicleEntity {
        VehicleEntity(
            id: id,
            name: name,
            make: "",
            model: "",
            year: nil,
            vin: nil,
            stsNumber: nil,
            createdAtEpochDay: 20_000,
        )
    }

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

    private func seedOdometer(
        in dependencies: AppDependencies,
        vehicleId: Int64,
        km: Int32,
    ) async throws {
        _ = try await dependencies.odometerRepository.add(
            params: OdometerEntryParams(
                vehicleId: vehicleId,
                epochDay: 20_000,
                km: km,
                note: nil,
            )
        )
    }

    private func waitUntil(
        timeoutNanoseconds: UInt64 = 2_000_000_000,
        condition: @MainActor () -> Bool,
    ) async -> Bool {
        let step: UInt64 = 10_000_000 // 10 ms
        var elapsed: UInt64 = 0
        while !condition() {
            if elapsed >= timeoutNanoseconds { return false }
            try? await Task.sleep(nanoseconds: step)
            elapsed += step
        }
        return true
    }

    /// Writes [content] into a fresh file URL (the ImportSectionTests pick
    /// fixture pattern).
    private func writeFile(_ content: String, in root: URL) -> URL {
        let url = root.appendingPathComponent("picked-\(UUID().uuidString)", isDirectory: false)
        try! content
            .data(using: .utf8)!
            .write(to: url, options: .atomic)
        return url
    }

    /// Minimal legacy CSV export: the `Сервис` section, its header and one
    /// service row (a verbatim row of the anonymized shared fixture).
    private static let legacyCsv = """
    Сервис
    Дата;Пробег;Вид сервиса;Название;Виды работ и детали;Стоимость деталей;Стоимость работ;Сумма;Место;Комментарий
    11.03.2026 0:00;36786;Запчасть;Фильтр маслянный;Фильтр маслянный (1*0);;;0;Сервис А;
    """

    // MARK: - Persistence (injected UserDefaults suite)

    @Test("a fresh store with no stored key starts at nil (never chosen)")
    func absentKeyMeansNeverChosen() {
        let (store, suiteName) = SelectionStoreFixtures.storeAndSuite()
        defer { UserDefaults().removePersistentDomain(forName: suiteName) }
        #expect(store.selectedVehicleId == nil)
    }

    @Test("a pick persists: a fresh store instance reads it back")
    func pickPersistsAcrossInstances() {
        let (store, suiteName) = SelectionStoreFixtures.storeAndSuite()
        defer { UserDefaults().removePersistentDomain(forName: suiteName) }
        let defaults = UserDefaults(suiteName: suiteName)!

        store.select(42)

        #expect(store.selectedVehicleId == 42)
        #expect(VehicleSelectionStore(defaults: defaults).selectedVehicleId == 42)
    }

    @Test("select(nil) removes the key: a fresh instance sees never-chosen again")
    func clearingRemovesTheKey() {
        let (store, suiteName) = SelectionStoreFixtures.storeAndSuite()
        defer { UserDefaults().removePersistentDomain(forName: suiteName) }
        let defaults = UserDefaults(suiteName: suiteName)!
        store.select(42)

        store.select(nil)

        #expect(store.selectedVehicleId == nil)
        #expect(defaults.object(forKey: VehicleSelectionStore.storageKey) == nil)
        #expect(VehicleSelectionStore(defaults: defaults).selectedVehicleId == nil)
    }

    // MARK: - Resolution (the Android resolveSelection semantics)

    @Test("resolve: the stored id wins while its vehicle exists")
    func storedIdWins() {
        let (store, suiteName) = SelectionStoreFixtures.storeAndSuite()
        defer { UserDefaults().removePersistentDomain(forName: suiteName) }
        let alpha = vehicle(1, "Alpha")
        let beta = vehicle(2, "Beta")
        store.select(2)

        #expect(store.resolve(vehicles: [alpha, beta])?.id == 2)
        #expect(store.resolve(vehicles: [alpha, beta])?.name == "Beta")
    }

    @Test("resolve: a stale or unset id falls back to the first vehicle")
    func staleAndUnsetFallBackToFirst() {
        let (store, suiteName) = SelectionStoreFixtures.storeAndSuite()
        defer { UserDefaults().removePersistentDomain(forName: suiteName) }
        let alpha = vehicle(1, "Alpha")
        let beta = vehicle(2, "Beta")

        // Stale: the stored vehicle is no longer in the garage.
        store.select(99)
        #expect(store.resolve(vehicles: [alpha, beta])?.id == 1)
        // Unset: never chosen.
        store.select(nil)
        #expect(store.resolve(vehicles: [alpha, beta])?.id == 1)
    }

    @Test("resolve: an empty garage resolves to nil")
    func emptyGarageResolvesToNil() {
        let (store, suiteName) = SelectionStoreFixtures.storeAndSuite()
        defer { UserDefaults().removePersistentDomain(forName: suiteName) }
        store.select(1)
        #expect(store.resolve(vehicles: []) == nil)
    }

    // MARK: - Cross-tab convergence (two view models, ONE store)

    @Test("a pick on one tab is the pick on the other; tab re-entry delivers its data")
    func pickConvergesAcrossTabs() async throws {
        let root = makeTempDirectory()
        let (store, suiteName) = SelectionStoreFixtures.storeAndSuite()
        defer {
            UserDefaults().removePersistentDomain(forName: suiteName)
            try? FileManager.default.removeItem(at: root)
        }
        let dependencies = AppDependencies(
            databaseURL: root.appendingPathComponent("carcare.db", isDirectory: false),
        )
        let alphaId = try await seedVehicle(in: dependencies, name: "Alpha")
        let betaId = try await seedVehicle(in: dependencies, name: "Beta")
        try await seedOdometer(in: dependencies, vehicleId: alphaId, km: 40_000)
        try await seedOdometer(in: dependencies, vehicleId: betaId, km: 90_000)

        let timeline = TimelineViewModel(dependencies: dependencies, selection: store)
        let parts = PartsViewModel(dependencies: dependencies, selection: store)
        timeline.start()
        parts.start()
        defer {
            timeline.stop()
            parts.stop()
        }

        // Both tabs heal to the same first vehicle on the shared store.
        let converged = await waitUntil {
            timeline.selectedVehicleId == alphaId && parts.selectedVehicleId == alphaId
        }
        #expect(converged)

        // A pick through the Timeline model: the store and the OTHER tab's
        // model observe the same id immediately (one source of truth).
        timeline.selectVehicle(betaId)
        #expect(store.selectedVehicleId == betaId)
        #expect(parts.selectedVehicleId == betaId)

        // Parts had already subscribed Alpha's data; the tab switch cycle
        // (stop → start, exactly what onDisappear/onAppear run) re-resolves
        // through the store and delivers BETA's odometer, not Alpha's.
        parts.stop()
        parts.start()
        let betaLoaded = await waitUntil { parts.latestOdometerKm == 90_000 }
        #expect(betaLoaded)
        #expect(parts.selectedVehicleId == betaId)
    }

    @Test("a deleted selected vehicle heals to the first car, written back into the store")
    func healingWritesBackIntoStore() async throws {
        let root = makeTempDirectory()
        let (store, suiteName) = SelectionStoreFixtures.storeAndSuite()
        defer {
            UserDefaults().removePersistentDomain(forName: suiteName)
            try? FileManager.default.removeItem(at: root)
        }
        let dependencies = AppDependencies(
            databaseURL: root.appendingPathComponent("carcare.db", isDirectory: false),
        )
        let alphaId = try await seedVehicle(in: dependencies, name: "Alpha")
        let betaId = try await seedVehicle(in: dependencies, name: "Beta")

        // The user picked Beta (the second car) before the tabs opened.
        store.select(betaId)
        let timeline = TimelineViewModel(dependencies: dependencies, selection: store)
        let parts = PartsViewModel(dependencies: dependencies, selection: store)
        timeline.start()
        parts.start()
        defer {
            timeline.stop()
            parts.stop()
        }
        let started = await waitUntil {
            timeline.selectedVehicleId == betaId && parts.selectedVehicleId == betaId
        }
        #expect(started)

        // Delete the SELECTED vehicle upstream (the repository path a
        // profile delete takes): the next vehicles emission heals both tabs
        // to the FIRST vehicle, and the resolution is written back so the
        // store holds it.
        try await dependencies.vehicleRepository.deleteById(id: betaId)
        let healed = await waitUntil {
            store.selectedVehicleId == alphaId
                && timeline.selectedVehicleId == alphaId
                && parts.selectedVehicleId == alphaId
        }
        #expect(healed)

        // Emptying the garage resolves to nil everywhere (the empty-garage
        // rule of resolveSelection).
        try await dependencies.vehicleRepository.deleteById(id: alphaId)
        let emptied = await waitUntil {
            store.selectedVehicleId == nil
                && timeline.selectedVehicleId == nil
                && parts.selectedVehicleId == nil
        }
        #expect(emptied)
    }

    // MARK: - Import targeting (ImportViewModel through the store)

    @Test("CSV import targets the vehicle the shared store selects, not getAll-first")
    func csvImportTargetsStoredSelection() async throws {
        let root = makeTempDirectory()
        let (store, suiteName) = SelectionStoreFixtures.storeAndSuite()
        defer {
            UserDefaults().removePersistentDomain(forName: suiteName)
            try? FileManager.default.removeItem(at: root)
        }
        let dependencies = AppDependencies(
            databaseURL: root.appendingPathComponent("carcare.db", isDirectory: false),
        )
        let alphaId = try await seedVehicle(in: dependencies, name: "Alpha")
        let betaId = try await seedVehicle(in: dependencies, name: "Beta")
        // The user's pick (Beta — deliberately NOT the getAll-first car).
        store.select(betaId)
        let model = ImportViewModel(dependencies: dependencies, selection: store)
        let url = writeFile(Self.legacyCsv, in: root)

        await model.importPickedFile(at: url, chosen: .csv)

        #expect(!model.showsReadFailure)
        #expect(try await dependencies.vehicleRepository.getAll().count == 2)
        let operations = try await dependencies.operationRepository.getAll()
        #expect(operations.count == 1)
        #expect(operations.first?.vehicleId == betaId)
        #expect(operations.first?.vehicleId != alphaId)
    }

    @Test("a stale stored id falls back to the first vehicle (and stays untouched)")
    func csvImportWithStaleStoreIdTargetsFirstVehicle() async throws {
        let root = makeTempDirectory()
        let (store, suiteName) = SelectionStoreFixtures.storeAndSuite()
        defer {
            UserDefaults().removePersistentDomain(forName: suiteName)
            try? FileManager.default.removeItem(at: root)
        }
        let dependencies = AppDependencies(
            databaseURL: root.appendingPathComponent("carcare.db", isDirectory: false),
        )
        let alphaId = try await seedVehicle(in: dependencies, name: "Alpha")
        _ = try await seedVehicle(in: dependencies, name: "Beta")
        store.select(99_999) // no such vehicle in the garage
        let model = ImportViewModel(dependencies: dependencies, selection: store)
        let url = writeFile(Self.legacyCsv, in: root)

        await model.importPickedFile(at: url, chosen: .csv)

        #expect(!model.showsReadFailure)
        let operations = try await dependencies.operationRepository.getAll()
        #expect(operations.count == 1)
        #expect(operations.first?.vehicleId == alphaId)
        // The import RESOLVES read-only — it does not heal the store (the
        // tabs' vehicles emissions are the write-back path, as on Android).
        #expect(store.selectedVehicleId == 99_999)
    }

    @Test("an empty garage still creates the target car despite a stored id")
    func csvImportOnEmptyGarageCreatesTarget() async throws {
        let root = makeTempDirectory()
        let (store, suiteName) = SelectionStoreFixtures.storeAndSuite()
        defer {
            UserDefaults().removePersistentDomain(forName: suiteName)
            try? FileManager.default.removeItem(at: root)
        }
        let dependencies = AppDependencies(
            databaseURL: root.appendingPathComponent("carcare.db", isDirectory: false),
        )
        store.select(99_999) // a stored id cannot help an empty garage
        let model = ImportViewModel(dependencies: dependencies, selection: store)
        let url = writeFile(Self.legacyCsv, in: root)

        await model.importPickedFile(at: url, chosen: .csv)

        #expect(!model.showsReadFailure)
        // The created-car path ran: one fresh vehicle holds the imported row.
        let vehicles = try await dependencies.vehicleRepository.getAll()
        #expect(vehicles.count == 1)
        #expect(vehicles.first?.name == ImportFormatters.createdVehicleName())
        let operations = try await dependencies.operationRepository.getAll()
        #expect(operations.count == 1)
        #expect(operations.first?.vehicleId == vehicles.first?.id)
    }
}
