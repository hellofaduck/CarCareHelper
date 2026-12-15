import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// Lifecycle and subscription regression tests for `TimelineViewModel` and
/// `AppDependencies` backed by an isolated temporary Room database.
@MainActor
struct TimelineViewModelTests {

    // MARK: - Helpers

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-timeline-tests-\(UUID().uuidString)", isDirectory: true)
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

    private func seedOperation(
        in dependencies: AppDependencies,
        vehicleId: Int64,
        epochDay: Int64,
        title: String,
        odometerKm: Int32? = nil,
        totalCost: Int64? = nil,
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
                totalCost: totalCost.map { KotlinLong(longLong: $0) },
                place: nil,
                comment: nil,
                items: [],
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

    @Test("stop followed by start keeps the selected vehicle feed populated without wiping it")
    func stopThenStartKeepsPopulatedFeed() async throws {
        let root = makeTempDirectory()
        // Nested missing directory also verifies AppDependencies creates parent folders.
        let dbURL = root
            .appendingPathComponent("nested", isDirectory: true)
            .appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: TimelineViewModel? = TimelineViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        try await seedOperation(
            in: dependencies!,
            vehicleId: vehicleId,
            epochDay: 20_000,
            title: "Oil change",
            odometerKm: 42_000,
            totalCost: 5_000,
        )
        try await seedOdometer(in: dependencies!, vehicleId: vehicleId, epochDay: 20_000, km: 42_000)

        model!.start()
        let loaded = await waitUntil {
            model!.dayGroups.count == 1 && model!.latestOdometerKm == 42_000
        }
        #expect(loaded)

        model!.stop()
        model!.start()
        // Immediately after re-subscribing the same car, kept feed must still be present.
        #expect(model!.selectedVehicleId == vehicleId)
        #expect(model!.dayGroups.count == 1)
        #expect(model!.latestOdometerKm == 42_000)
    }

    @Test("selectVehicle while stopped clears stale data without opening live subscriptions")
    func selectVehicleWhileStoppedDoesNotSubscribe() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: TimelineViewModel? = TimelineViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let firstId = try await seedVehicle(in: dependencies!, name: "Alpha")
        let secondId = try await seedVehicle(in: dependencies!, name: "Beta")
        try await seedOperation(in: dependencies!, vehicleId: firstId, epochDay: 20_000, title: "Alpha Op")
        try await seedOdometer(in: dependencies!, vehicleId: firstId, epochDay: 20_000, km: 40_000)
        try await seedOperation(in: dependencies!, vehicleId: secondId, epochDay: 20_001, title: "Beta Op")
        try await seedOdometer(in: dependencies!, vehicleId: secondId, epochDay: 20_001, km: 90_000)

        model!.start()
        let loadedFirst = await waitUntil {
            model!.selectedVehicleId == firstId && model!.latestOdometerKm == 40_000 && model!.dayGroups.count == 1
        }
        #expect(loadedFirst)

        model!.stop()
        model!.selectVehicle(secondId)
        #expect(model!.selectedVehicleId == secondId)
        #expect(model!.dayGroups.isEmpty)
        #expect(model!.latestOdometerKm == nil)

        // While stopped, Beta's data must NOT stream in.
        try? await Task.sleep(nanoseconds: 150_000_000)
        #expect(model!.dayGroups.isEmpty)
        #expect(model!.latestOdometerKm == nil)

        // Restarting subscribes to Beta and delivers its feed.
        model!.start()
        let loadedSecond = await waitUntil {
            model!.latestOdometerKm == 90_000 && model!.dayGroups.count == 1
        }
        #expect(loadedSecond)
    }

    @Test("switching vehicles cancels the previous vehicle's subscriptions")
    func vehicleSwitchCancelsOldSubscriptions() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: TimelineViewModel? = TimelineViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let firstId = try await seedVehicle(in: dependencies!, name: "Alpha")
        let secondId = try await seedVehicle(in: dependencies!, name: "Beta")
        try await seedOperation(in: dependencies!, vehicleId: firstId, epochDay: 20_000, title: "Alpha Op")
        try await seedOdometer(in: dependencies!, vehicleId: firstId, epochDay: 20_000, km: 40_000)
        try await seedOperation(in: dependencies!, vehicleId: secondId, epochDay: 20_001, title: "Beta Op")
        try await seedOdometer(in: dependencies!, vehicleId: secondId, epochDay: 20_001, km: 90_000)

        model!.start()
        let loadedFirst = await waitUntil {
            model!.selectedVehicleId == firstId && model!.latestOdometerKm == 40_000
        }
        #expect(loadedFirst)

        model!.selectVehicle(secondId)
        let loadedSecond = await waitUntil {
            model!.latestOdometerKm == 90_000 && model!.dayGroups.count == 1
        }
        #expect(loadedSecond)

        // Mutating Alpha must NOT affect Beta's feed or odometer.
        try await seedOperation(in: dependencies!, vehicleId: firstId, epochDay: 20_005, title: "Alpha New")
        try await seedOdometer(in: dependencies!, vehicleId: firstId, epochDay: 20_005, km: 120_000)
        try? await Task.sleep(nanoseconds: 150_000_000)

        #expect(model!.selectedVehicleId == secondId)
        #expect(model!.latestOdometerKm == 90_000)
        #expect(model!.dayGroups.count == 1)
        if case .operation(let op) = model!.dayGroups.first?.rows.first {
            #expect(op.title == "Beta Op")
        } else {
            Issue.record("expected Beta Op row, got \(model!.dayGroups)")
        }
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

        weak var weakModel: TimelineViewModel?
        do {
            let model = TimelineViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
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

    // MARK: - Feed loading gate (no empty-state flash)

    @Test("a vehicle switch suppresses the empty state until the new feed arrives")
    func vehicleSwitchSuppressesEmptyStateUntilFeedArrives() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: TimelineViewModel? = TimelineViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let firstId = try await seedVehicle(in: dependencies!, name: "Alpha")
        let secondId = try await seedVehicle(in: dependencies!, name: "Beta")
        try await seedOperation(in: dependencies!, vehicleId: firstId, epochDay: 20_000, title: "Alpha Op")
        try await seedOdometer(in: dependencies!, vehicleId: firstId, epochDay: 20_000, km: 40_000)
        try await seedOperation(in: dependencies!, vehicleId: secondId, epochDay: 20_001, title: "Beta Op")
        try await seedOdometer(in: dependencies!, vehicleId: secondId, epochDay: 20_001, km: 90_000)

        model!.start()
        let loadedFirst = await waitUntil {
            model!.selectedVehicleId == firstId && !model!.isLoadingFeed && model!.dayGroups.count == 1
        }
        #expect(loadedFirst)

        // The switch clears the feed synchronously; the «no records» hint must
        // stay hidden (loading gate on) while the new subscription answers.
        model!.selectVehicle(secondId)
        #expect(model!.isLoadingFeed)

        let loadedSecond = await waitUntil { !model!.isLoadingFeed && model!.dayGroups.count == 1 }
        #expect(loadedSecond)
        #expect(model!.latestOdometerKm == 90_000)
    }

    @Test("an empty vehicle shows its empty state only after both streams delivered")
    func emptyVehicleShowsEmptyStateOnlyAfterDataArrived() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: TimelineViewModel? = TimelineViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let withRecordsId = try await seedVehicle(in: dependencies!, name: "Alpha")
        let emptyId = try await seedVehicle(in: dependencies!, name: "Empty")
        try await seedOperation(in: dependencies!, vehicleId: withRecordsId, epochDay: 20_000, title: "Alpha Op")
        try await seedOdometer(in: dependencies!, vehicleId: withRecordsId, epochDay: 20_000, km: 40_000)

        model!.start()
        let loadedFirst = await waitUntil {
            model!.selectedVehicleId == withRecordsId && !model!.isLoadingFeed && model!.dayGroups.count == 1
        }
        #expect(loadedFirst)

        model!.selectVehicle(emptyId)
        // First emission pending: the empty state is suppressed…
        #expect(model!.isLoadingFeed)
        // …and only after both (empty) streams delivered does it legitimately render.
        let settled = await waitUntil { !model!.isLoadingFeed }
        #expect(settled)
        #expect(model!.dayGroups.isEmpty)
    }

    // MARK: - Planned block (future-dated records)

    @Test("future-dated records feed the planned block; the history keeps today and earlier")
    func plannedBlockSplitsFutureRecordsFromHistory() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: TimelineViewModel? = TimelineViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        // One future-dated record and one past one, relative to the model's
        // today rule (PartsLogic.todayEpochDay — the Android
        // LocalDate.now().toEpochDay() convention), so the test never ages out.
        let today = PartsLogic.todayEpochDay()
        try await seedOperation(in: dependencies!, vehicleId: vehicleId, epochDay: today + 7, title: "Planned service")
        try await seedOperation(in: dependencies!, vehicleId: vehicleId, epochDay: today - 3, title: "Past service")
        try await seedOdometer(in: dependencies!, vehicleId: vehicleId, epochDay: today - 10, km: 100_000)

        model!.start()
        let loaded = await waitUntil {
            !model!.isLoadingFeed
                && model!.plannedDayGroups.count == 1
                // History: the past operation's day PLUS the standalone
                // reading's day (carried by no operation).
                && model!.dayGroups.count == 2
        }
        #expect(loaded)
        // The future day sits in the planned block, the past day in history —
        // latestOdometerKm is computed BEFORE the split and stays untouched.
        #expect(model!.latestOdometerKm == 100_000)
        if case .operation(let planned) = model!.plannedDayGroups.first?.rows.first {
            #expect(planned.title == "Planned service")
            #expect(planned.epochDay == today + 7)
        } else {
            Issue.record("expected a planned operation row, got \(model!.plannedDayGroups)")
        }
        if case .operation(let history) = model!.dayGroups.first?.rows.first {
            #expect(history.title == "Past service")
            #expect(history.epochDay == today - 3)
        } else {
            Issue.record("expected a history operation row, got \(model!.dayGroups)")
        }
    }
}
