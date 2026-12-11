import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// Lifecycle and subscription regression tests for `ServicesViewModel` backed
/// by an isolated temporary Room database — the same isolated-temp-DB pattern
/// as `PartsViewModelTests` (seed/subscribe/open history/stop/dealloc).
@MainActor
struct ServicesViewModelTests {

    // MARK: - Helpers

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-services-tests-\(UUID().uuidString)", isDirectory: true)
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

    private func seedPreset(
        in dependencies: AppDependencies,
        name: String,
    ) async throws -> Int64 {
        let id = try await dependencies.servicePresetRepository.save(
            params: ServicePresetParams(
                id: 0,
                name: name,
                contact: nil,
                address: nil,
                typicalWork: nil,
                mapsUrl: nil,
            )
        )
        return id.int64Value
    }

    private func seedOperation(
        in dependencies: AppDependencies,
        vehicleId: Int64,
        epochDay: Int64,
        title: String,
        odometerKm: Int32? = nil,
        place: String? = nil,
    ) async throws {
        _ = try await dependencies.operationRepository.save(
            params: OperationParams(
                id: 0,
                vehicleId: vehicleId,
                epochDay: epochDay,
                odometerKm: odometerKm.map { KotlinInt(int: $0) },
                category: .maintenance,
                title: title,
                details: nil,
                partsCost: nil,
                laborCost: nil,
                totalCost: nil,
                place: place,
                comment: nil,
                isMaintenance: false,
                items: [],
            )
        )
    }

    // MARK: - Lifecycle regressions

    @Test("opening a service lists its works newest-first across case and whitespace differences")
    func openHistoryListsMatchingWorksNewestFirst() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: ServicesViewModel? = ServicesViewModel(dependencies: dependencies!)
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        let presetId = try await seedPreset(in: dependencies!, name: "Автосервис на Садовой")
        try await seedPreset(in: dependencies!, name: "Шиномонтаж")
        // Two works at preset #1, hand-typed with DIFFERENT case and
        // surrounding whitespace — the trimmed case-insensitive match must
        // still find them; one work at an unrelated place stays out.
        try await seedOperation(
            in: dependencies!,
            vehicleId: vehicleId,
            epochDay: 19_900,
            title: "Замена колодок",
            odometerKm: 118_400,
            place: "  автосервис на садовой ",
        )
        try await seedOperation(
            in: dependencies!,
            vehicleId: vehicleId,
            epochDay: 20_100,
            title: "Замена масла",
            odometerKm: 120_000,
            place: "Автосервис на Садовой",
        )
        try await seedOperation(
            in: dependencies!,
            vehicleId: vehicleId,
            epochDay: 20_050,
            title: "Замена свечей",
            place: "Другой сервис",
        )

        model!.start()
        let presetsLoaded = await waitUntil { model!.services.count == 2 }
        #expect(presetsLoaded)

        model!.openHistory(presetId)
        let historyLoaded = await waitUntil { model!.history.count == 2 }
        #expect(historyLoaded)
        #expect(model!.historyService?.name == "Автосервис на Садовой")
        // Newest first, with the odometer of every visit.
        #expect(model!.history.map(\.title) == ["Замена масла", "Замена колодок"])
        #expect(model!.history.map(\.epochDay) == [20_100, 19_900])
        #expect(model!.history.map(\.odometerKm) == [120_000, 118_400])
    }

    @Test("closing the history returns to the plain list, a serviceless preset shows no works")
    func closeHistoryAndEmptyPreset() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: ServicesViewModel? = ServicesViewModel(dependencies: dependencies!)
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        let presetId = try await seedPreset(in: dependencies!, name: "Автосервис на Садовой")
        let otherPresetId = try await seedPreset(in: dependencies!, name: "Шиномонтаж")
        try await seedOperation(
            in: dependencies!,
            vehicleId: vehicleId,
            epochDay: 20_100,
            title: "Замена масла",
            place: "Автосервис на Садовой",
        )

        model!.start()
        let presetsLoaded = await waitUntil { model!.services.count == 2 }
        #expect(presetsLoaded)

        model!.openHistory(presetId)
        let historyLoaded = await waitUntil { model!.history.count == 1 }
        #expect(historyLoaded)

        model!.closeHistory()
        #expect(model!.historyService == nil)
        #expect(model!.history.isEmpty)

        // The other preset has no works at its place — an empty history.
        model!.openHistory(otherPresetId)
        let otherHistorySettled = await waitUntil { model!.historyService?.id == otherPresetId }
        #expect(otherHistorySettled)
        #expect(model!.history.isEmpty)
    }

    @Test("the view model deallocates with active subscriptions without retain cycles")
    func viewModelDeallocatesWithoutRetainCycle() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        defer {
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        let presetId = try await seedPreset(in: dependencies!, name: "Автосервис на Садовой")
        try await seedOperation(
            in: dependencies!,
            vehicleId: vehicleId,
            epochDay: 20_100,
            title: "Замена масла",
            place: "Автосервис на Садовой",
        )

        weak var weakModel: ServicesViewModel?
        do {
            let model = ServicesViewModel(dependencies: dependencies!)
            weakModel = model
            model.start()
            let presetsLoaded = await waitUntil { model.services.count == 1 }
            #expect(presetsLoaded)
            model.openHistory(presetId)
            let historyLoaded = await waitUntil { model.history.count == 1 }
            #expect(historyLoaded)
            // Deliberately leave subscriptions active — isolated deinit must cancel them.
        }
        #expect(weakModel == nil)

        // Subsequent DB writes must not crash after deinit cancelled the subscriptions.
        try await seedOperation(
            in: dependencies!,
            vehicleId: vehicleId,
            epochDay: 20_101,
            title: "Замена колодок",
            place: "Автосервис на Садовой",
        )
        try? await Task.sleep(nanoseconds: 50_000_000)
    }
}
