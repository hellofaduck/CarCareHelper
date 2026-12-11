import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// Lifecycle and subscription regression tests for `PartsViewModel` backed by
/// an isolated temporary Room database — the same isolated-temp-DB pattern as
/// `TimelineViewModelTests` (subscribe/switch/stop/dealloc).
@MainActor
struct PartsViewModelTests {

    // MARK: - Helpers

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-parts-tests-\(UUID().uuidString)", isDirectory: true)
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

    private func seedVehicle(
        in dependencies: AppDependencies,
        name: String,
    ) async throws -> Int64 {
        let id = try await dependencies.vehicleRepository.save(
            params: VehicleParams(
                id: 0,
                name: name,
                make: "Toyota",
                model: "Camry",
                year: nil,
                vin: nil,
                stsNumber: nil,
                createdAtEpochDay: 20_000,
            )
        )
        return id.int64Value
    }

    private func seedPart(
        in dependencies: AppDependencies,
        vehicleId: Int64,
        name: String,
        installedEpochDay: Int64,
        installedKm: Int32? = nil,
        intervalKm: Int32? = nil,
        intervalMonths: Int32? = nil,
        status: PartStatus = .active,
        removedEpochDay: Int64? = nil,
        removedKm: Int32? = nil,
    ) async throws {
        _ = try await dependencies.partRepository.save(
            params: PartParams(
                id: 0,
                vehicleId: vehicleId,
                name: name,
                tag: nil,
                installedEpochDay: installedEpochDay,
                installedKm: installedKm.map { KotlinInt(int: $0) },
                intervalKm: intervalKm.map { KotlinInt(int: $0) },
                intervalMonths: intervalMonths.map { KotlinInt(int: $0) },
                status: status,
                operationId: nil,
                notes: nil,
                removedEpochDay: removedEpochDay.map { KotlinLong(longLong: $0) },
                removedKm: removedKm.map { KotlinInt(int: $0) },
                isRoutineService: false,
            )
        )
    }

    private func seedOdometer(
        in dependencies: AppDependencies,
        vehicleId: Int64,
        epochDay: Int64,
        km: Int32,
    ) async throws {
        _ = try await dependencies.odometerRepository.add(
            params: OdometerEntryParams(
                vehicleId: vehicleId,
                epochDay: epochDay,
                km: km,
                note: nil,
            )
        )
    }

    // MARK: - Lifecycle regressions

    @Test("stop followed by start keeps the selected vehicle cards populated without wiping them")
    func stopThenStartKeepsPopulatedCards() async throws {
        let root = makeTempDirectory()
        // Nested missing directory also verifies AppDependencies creates parent folders.
        let dbURL = root
            .appendingPathComponent("nested", isDirectory: true)
            .appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PartsViewModel? = PartsViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        try await seedOdometer(in: dependencies!, vehicleId: vehicleId, epochDay: 20_000, km: 105_000)
        try await seedPart(
            in: dependencies!,
            vehicleId: vehicleId,
            name: "Engine oil",
            installedEpochDay: 20_000,
            installedKm: 100_000,
            intervalKm: 10_000,
        )
        try await seedPart(
            in: dependencies!,
            vehicleId: vehicleId,
            name: "Old pads",
            installedEpochDay: 19_000,
            installedKm: 90_000,
            status: .replaced,
            removedEpochDay: 20_010,
            removedKm: 101_000,
        )

        model!.start()
        let loaded = await waitUntil {
            model!.activeParts.count == 1
                && model!.archivedParts.count == 1
                && model!.latestOdometerKm == 105_000
        }
        #expect(loaded)
        // The active card carries live wear; the archive card does not.
        let active = model!.activeParts.first
        #expect(active?.entity.name == "Engine oil")
        #expect(active?.wear.tracked == true)
        #expect(active?.wear.remainingKm == 5_000)
        #expect(model!.archivedParts.first?.entity.status == .replaced)
        #expect(model!.archivedParts.first?.wear.tracked == false)

        model!.stop()
        model!.start()
        // Immediately after re-subscribing the same car, kept cards must still be present.
        #expect(model!.selectedVehicleId == vehicleId)
        #expect(model!.activeParts.count == 1)
        #expect(model!.archivedParts.count == 1)
        #expect(model!.latestOdometerKm == 105_000)
    }

    @Test("selectVehicle while stopped clears stale data without opening live subscriptions")
    func selectVehicleWhileStoppedDoesNotSubscribe() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PartsViewModel? = PartsViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let firstId = try await seedVehicle(in: dependencies!, name: "Alpha")
        let secondId = try await seedVehicle(in: dependencies!, name: "Beta")
        try await seedOdometer(in: dependencies!, vehicleId: firstId, epochDay: 20_000, km: 40_000)
        try await seedPart(
            in: dependencies!,
            vehicleId: firstId,
            name: "Alpha filter",
            installedEpochDay: 20_000,
            installedKm: 40_000,
            intervalKm: 10_000,
        )
        try await seedOdometer(in: dependencies!, vehicleId: secondId, epochDay: 20_001, km: 90_000)
        try await seedPart(
            in: dependencies!,
            vehicleId: secondId,
            name: "Beta plugs",
            installedEpochDay: 20_001,
            installedKm: 90_000,
            intervalKm: 20_000,
        )

        model!.start()
        let loadedFirst = await waitUntil {
            model!.selectedVehicleId == firstId
                && model!.latestOdometerKm == 40_000
                && model!.activeParts.count == 1
        }
        #expect(loadedFirst)

        model!.stop()
        model!.selectVehicle(secondId)
        #expect(model!.selectedVehicleId == secondId)
        #expect(model!.activeParts.isEmpty)
        #expect(model!.archivedParts.isEmpty)
        #expect(model!.latestOdometerKm == nil)

        // While stopped, Beta's data must NOT stream in.
        try? await Task.sleep(nanoseconds: 150_000_000)
        #expect(model!.activeParts.isEmpty)
        #expect(model!.latestOdometerKm == nil)

        // Restarting subscribes to Beta and delivers its cards.
        model!.start()
        let loadedSecond = await waitUntil {
            model!.latestOdometerKm == 90_000 && model!.activeParts.count == 1
        }
        #expect(loadedSecond)
        #expect(model!.activeParts.first?.entity.name == "Beta plugs")
    }

    @Test("a part installed after the stream started lands in the split without a resubscribe")
    func newPartFlowsThroughTheLiveStream() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PartsViewModel? = PartsViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        try await seedOdometer(in: dependencies!, vehicleId: vehicleId, epochDay: 20_000, km: 50_000)

        model!.start()
        let loadedEmpty = await waitUntil { model!.selectedVehicleId == vehicleId && model!.activeParts.isEmpty && !model!.initialLoading }
        #expect(loadedEmpty)

        try await seedPart(
            in: dependencies!,
            vehicleId: vehicleId,
            name: "Cabin filter",
            installedEpochDay: 20_000,
            installedKm: 50_000,
            intervalMonths: 12,
        )
        let loadedPart = await waitUntil { model!.activeParts.count == 1 }
        #expect(loadedPart)
        let card = model!.activeParts.first
        #expect(card?.entity.name == "Cabin filter")
        // Months-only tracking: no km remaining, a due date a year out.
        #expect(card?.wear.remainingKm == nil)
        #expect(card?.wear.remainingDays != nil)
    }

    @Test("view model deallocates with active subscriptions without retain cycles")
    func viewModelDeallocatesWithoutRetainCycle() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        defer {
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        try await seedOdometer(in: dependencies!, vehicleId: vehicleId, epochDay: 20_000, km: 15_000)

        weak var weakModel: PartsViewModel?
        do {
            let model = PartsViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
            weakModel = model
            model.start()
            let loaded = await waitUntil { model.latestOdometerKm == 15_000 }
            #expect(loaded)
            // Deliberately leave subscriptions active — isolated deinit must cancel them.
        }
        #expect(weakModel == nil)

        // Subsequent DB writes must not crash after deinit cancelled the subscriptions.
        try await seedOdometer(in: dependencies!, vehicleId: vehicleId, epochDay: 20_001, km: 16_000)
        try? await Task.sleep(nanoseconds: 50_000_000)
    }
}
