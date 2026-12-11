import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// Lifecycle and subscription regression tests for `PlanViewModel` backed by
/// an isolated temporary Room database — the same isolated-temp-DB pattern as
/// `TimelineViewModelTests`/`PartsViewModelTests` (subscribe/switch/stop/
/// dealloc). Seeds write through the repository exactly like the parts
/// fixtures do; the app surface itself stays write-free.
@MainActor
struct PlanViewModelTests {

    // MARK: - Helpers

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-plan-tests-\(UUID().uuidString)", isDirectory: true)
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

    private func seedPlan(
        in dependencies: AppDependencies,
        vehicleId: Int64,
        title: String,
        dueEpochDay: Int64? = nil,
        dueKm: Int32? = nil,
        notes: String? = nil,
    ) async throws {
        _ = try await dependencies.plannedMaintenanceRepository.save(
            params: PlannedMaintenanceParams(
                id: 0,
                vehicleId: vehicleId,
                presetId: nil,
                title: title,
                dueEpochDay: dueEpochDay.map { KotlinLong(longLong: $0) },
                dueKm: dueKm.map { KotlinInt(int: $0) },
                status: .planned,
                notes: notes,
            )
        )
    }

    // MARK: - Lifecycle regressions

    @Test("stop followed by start keeps the selected vehicle's plan cards populated without wiping them")
    func stopThenStartKeepsPopulatedCards() async throws {
        let root = makeTempDirectory()
        // Nested missing directory also verifies AppDependencies creates parent folders.
        let dbURL = root
            .appendingPathComponent("nested", isDirectory: true)
            .appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PlanViewModel? = PlanViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let today = PartsLogic.todayEpochDay()
        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        try await seedOdometer(in: dependencies!, vehicleId: vehicleId, epochDay: today - 10, km: 104_000)
        try await seedPlan(
            in: dependencies!,
            vehicleId: vehicleId,
            title: "Late oil",
            dueEpochDay: today - 2,
            notes: " 5W-30, 4.5 l ",
        )
        try await seedPlan(
            in: dependencies!,
            vehicleId: vehicleId,
            title: "Cabin filter",
            dueEpochDay: today + 10,
        )
        try await seedPlan(in: dependencies!, vehicleId: vehicleId, title: "Undated idea")

        model!.start()
        let loaded = await waitUntil {
            model!.cards.count == 3 && model!.latestOdometerKm == 104_000
        }
        #expect(loaded)
        // Repository (id) order — no re-sort on the plans list.
        #expect(model!.cards.map(\.entity.title) == ["Late oil", "Cabin filter", "Undated idea"])
        // Badge semantics from the shared engine: overdue, approaching, quiet.
        #expect(model!.cards[0].badge == .overdue)
        #expect(model!.cards[1].badge == .soon)
        #expect(model!.cards[2].badge == nil)
        // The overdue countdown is suppressed; the approaching one counts.
        #expect(model!.cards[0].daysLeft == nil)
        #expect(model!.cards[1].daysLeft == 10)
        #expect(model!.cards[2].daysLeft == nil)
        // Notes surface trimmed.
        #expect(model!.cards[0].entity.notes == " 5W-30, 4.5 l ")

        model!.stop()
        model!.start()
        // Immediately after re-subscribing the same car, kept cards must still be present.
        #expect(model!.selectedVehicleId == vehicleId)
        #expect(model!.cards.count == 3)
        #expect(model!.latestOdometerKm == 104_000)
    }

    @Test("selectVehicle while stopped clears stale data without opening live subscriptions")
    func selectVehicleWhileStoppedDoesNotSubscribe() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PlanViewModel? = PlanViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let today = PartsLogic.todayEpochDay()
        let firstId = try await seedVehicle(in: dependencies!, name: "Alpha")
        let secondId = try await seedVehicle(in: dependencies!, name: "Beta")
        try await seedPlan(
            in: dependencies!,
            vehicleId: firstId,
            title: "Alpha oil",
            dueEpochDay: today - 2,
        )
        try await seedOdometer(in: dependencies!, vehicleId: firstId, epochDay: today - 10, km: 40_000)
        try await seedPlan(
            in: dependencies!,
            vehicleId: secondId,
            title: "Beta plugs",
            dueEpochDay: today + 7,
        )
        try await seedOdometer(in: dependencies!, vehicleId: secondId, epochDay: today - 10, km: 90_000)

        model!.start()
        let loadedFirst = await waitUntil {
            model!.selectedVehicleId == firstId
                && model!.latestOdometerKm == 40_000
                && model!.cards.count == 1
        }
        #expect(loadedFirst)

        model!.stop()
        model!.selectVehicle(secondId)
        #expect(model!.selectedVehicleId == secondId)
        #expect(model!.cards.isEmpty)
        #expect(model!.latestOdometerKm == nil)

        // While stopped, Beta's data must NOT stream in.
        try? await Task.sleep(nanoseconds: 150_000_000)
        #expect(model!.cards.isEmpty)
        #expect(model!.latestOdometerKm == nil)

        // Restarting subscribes to Beta and delivers its cards.
        model!.start()
        let loadedSecond = await waitUntil {
            model!.latestOdometerKm == 90_000 && model!.cards.count == 1
        }
        #expect(loadedSecond)
        #expect(model!.cards.first?.entity.title == "Beta plugs")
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

        let today = PartsLogic.todayEpochDay()
        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        try await seedOdometer(in: dependencies!, vehicleId: vehicleId, epochDay: today - 10, km: 15_000)
        try await seedPlan(
            in: dependencies!,
            vehicleId: vehicleId,
            title: "Brake pads",
            dueEpochDay: today + 3,
        )

        weak var weakModel: PlanViewModel?
        do {
            let model = PlanViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
            weakModel = model
            model.start()
            let loaded = await waitUntil { model.latestOdometerKm == 15_000 && model.cards.count == 1 }
            #expect(loaded)
            // Deliberately leave subscriptions active — isolated deinit must cancel them.
        }
        #expect(weakModel == nil)

        // Subsequent DB writes must not crash after deinit cancelled the subscriptions.
        try await seedPlan(in: dependencies!, vehicleId: vehicleId, title: "Latecomer", dueEpochDay: today - 1)
        try? await Task.sleep(nanoseconds: 50_000_000)
    }
}
