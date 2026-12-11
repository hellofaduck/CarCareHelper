import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// The pure oil-check math (`OilCheckLogic`) — mirrors of the Android
/// `OilCheckDelta` + `oilCheckRows` semantics (ui/profile/OilCheckSection.kt),
/// fed with entities built through the exported Kotlin initializers (the
/// `ProfileStatsTests` pattern).
struct OilCheckLogicTests {

    // MARK: - Fixtures

    private func check(
        id: Int64,
        epochDay: Int64,
        odometerKm: Int32?,
        levelPercent: Int32,
    ) -> OilCheckEntity {
        OilCheckEntity(
            id: id,
            vehicleId: 1,
            epochDay: epochDay,
            odometerKm: odometerKm.map { KotlinInt(int: $0) },
            levelPercent: levelPercent,
        )
    }

    // MARK: - Row ordering (Android oilCheckRows)

    @Test("rows order newest first, id breaks same-day ties")
    func ordering() {
        let rows = OilCheckLogic.rows(checks: [
            check(id: 1, epochDay: 20_100, odometerKm: 131_000, levelPercent: 95),
            check(id: 3, epochDay: 20_100, odometerKm: 131_500, levelPercent: 90),
            check(id: 2, epochDay: 20_142, odometerKm: 134_100, levelPercent: 80),
        ])
        // Newest day first; within the same day the higher id (the later
        // insert) wins — Android's thenByDescending tie-break.
        #expect(rows.map { $0.check.id } == [2, 3, 1])
    }

    @Test("a single check carries no delta and no comparison rate")
    func singleCheck() {
        let rows = OilCheckLogic.rows(checks: [
            check(id: 1, epochDay: 20_100, odometerKm: 131_000, levelPercent: 95),
        ])
        #expect(rows.count == 1)
        #expect(rows[0].delta == nil)
        #expect(rows[0].previousMlPer1000Km == nil)
    }

    // MARK: - Delta (Android OilCheckDelta)

    @Test("the delta is signed level/day difference, km only when both carry an odometer")
    func deltaFields() throws {
        let rows = OilCheckLogic.rows(checks: [
            check(id: 1, epochDay: 20_100, odometerKm: 131_000, levelPercent: 95),
            check(id: 2, epochDay: 20_142, odometerKm: 134_100, levelPercent: 80),
        ])
        let delta = try #require(rows[0].delta)
        #expect(delta.levelPercent == -15)
        #expect(delta.days == 42)
        #expect(delta.km == 3_100)
        // The older row (the last) has no delta at all.
        #expect(rows[1].delta == nil)
    }

    @Test("a missing odometer on EITHER side drops the km part")
    func deltaNeedsBothOdometers() {
        let both = OilCheckLogic.rows(checks: [
            check(id: 1, epochDay: 20_100, odometerKm: nil, levelPercent: 95),
            check(id: 2, epochDay: 20_142, odometerKm: 134_100, levelPercent: 80),
        ])
        #expect(both[0].delta?.km == nil)

        let neither = OilCheckLogic.rows(checks: [
            check(id: 1, epochDay: 20_100, odometerKm: nil, levelPercent: 95),
            check(id: 2, epochDay: 20_142, odometerKm: nil, levelPercent: 80),
        ])
        #expect(neither[0].delta?.km == nil)
    }

    // MARK: - Millilitres and burn rate (Android millilitres / mlPer1000Km)

    @Test("one percent point is ten millilitres, magnitude only")
    func millilitres() throws {
        let rows = OilCheckLogic.rows(checks: [
            check(id: 1, epochDay: 20_100, odometerKm: 131_000, levelPercent: 95),
            check(id: 2, epochDay: 20_142, odometerKm: 134_100, levelPercent: 80),
        ])
        let delta = try #require(rows[0].delta)
        #expect(delta.millilitres == 150)
    }

    @Test("the burn rate shows only for a long-enough declining interval")
    func burnRateGates() throws {
        let declining = OilCheckLogic.rows(checks: [
            check(id: 1, epochDay: 20_100, odometerKm: 131_000, levelPercent: 95),
            check(id: 2, epochDay: 20_142, odometerKm: 134_100, levelPercent: 80),
        ])
        // 150 ml over 3,100 km → 48.38… → 48 ml / 1000 km.
        #expect(declining[0].delta?.mlPer1000Km == 48)

        // A short interval (a top-up day, a garage hop) carries no rate yet.
        let short = OilCheckLogic.rows(checks: [
            check(id: 1, epochDay: 20_140, odometerKm: 134_000, levelPercent: 95),
            check(id: 2, epochDay: 20_142, odometerKm: 134_100, levelPercent: 80),
        ])
        #expect(short[0].delta?.mlPer1000Km == nil)

        // A level INCREASE (a top-up) never produces a rate.
        let topped = OilCheckLogic.rows(checks: [
            check(id: 1, epochDay: 20_100, odometerKm: 131_000, levelPercent: 60),
            check(id: 2, epochDay: 20_142, odometerKm: 134_100, levelPercent: 80),
        ])
        #expect(topped[0].delta?.mlPer1000Km == nil)

        // No odometer, no rate — the denominator does not exist.
        let noKm = OilCheckLogic.rows(checks: [
            check(id: 1, epochDay: 20_100, odometerKm: nil, levelPercent: 95),
            check(id: 2, epochDay: 20_142, odometerKm: nil, levelPercent: 80),
        ])
        #expect(noKm[0].delta?.mlPer1000Km == nil)
    }

    @Test("the comparison rate comes from the next older interval")
    func previousRate() throws {
        // newest → mid: −15% (150 ml) over 3,100 km (rate 48);
        // mid → oldest: −20% (200 ml) over 1,000 km (rate 200).
        let rows = OilCheckLogic.rows(checks: [
            check(id: 1, epochDay: 20_050, odometerKm: 130_000, levelPercent: 100),
            check(id: 2, epochDay: 20_100, odometerKm: 131_000, levelPercent: 80),
            check(id: 3, epochDay: 20_142, odometerKm: 134_100, levelPercent: 65),
        ])
        #expect(rows[0].delta?.mlPer1000Km == 48)
        #expect(rows[1].delta?.mlPer1000Km == 200)
        // The newest row compares against the OLDER interval's rate.
        #expect(rows[0].previousMlPer1000Km == 200)
        // The mid row's next-older interval (oldest) has no delta → nil.
        #expect(rows[1].previousMlPer1000Km == nil)
    }

    // MARK: - Signed rate (Android signedRateValue)

    @Test("rate diffs render +N, −N or 0", arguments: [
        (Int32(24), "+24"),
        (Int32(-13), "−13"),
        (Int32(0), "0"),
    ])
    func signedRate(diff: Int32, expected: String) {
        #expect(OilCheckLogic.signedRateValue(diff) == expected)
    }
}

/// Oil CRUD and reminder-interval wiring of `ProfileViewModel` backed by an
/// isolated temporary Room database — the same isolated-temp-DB pattern as
/// `ProfileViewModelTests` (ProfileTests.swift). Streams are the source of
/// truth: every expectation waits for the view model's oil state to catch up.
@MainActor
struct OilCheckViewModelTests {

    // MARK: - Helpers

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-oil-tests-\(UUID().uuidString)", isDirectory: true)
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

    private func makeDependencies() -> (dependencies: AppDependencies, root: URL) {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        let dependencies = AppDependencies(databaseURL: dbURL)
        return (dependencies, root)
    }

    private func seedVehicle(in dependencies: AppDependencies) async throws -> VehicleEntity {
        let id = try await dependencies.vehicleRepository.save(
            params: VehicleParams(
                id: 0,
                name: "Daily",
                make: "Toyota",
                model: "Corolla",
                year: nil,
                vin: nil,
                stsNumber: nil,
                createdAtEpochDay: 20_000,
            )
        )
        return try #require(await dependencies.vehicleRepository.getById(id: id.int64Value))
    }

    // MARK: - Record a check (Android recordOilCheck)

    @Test("recording stores the check and back-fills the odometer log above it")
    func recordBackfillsOdometer() async throws {
        let (created, root) = makeDependencies()
        var dependencies: AppDependencies? = created
        var model: ProfileViewModel? = nil
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicle = try await seedVehicle(in: dependencies!)
        model = ProfileViewModel(dependencies: dependencies!, vehicleId: vehicle.id)
        model!.start()
        let loaded = await waitUntil { model?.vehicle?.id == vehicle.id }
        #expect(loaded)

        model!.recordOilCheck(OilCheckInput(
            epochDay: 20_150,
            odometerKm: 50_000,
            levelPercent: 90,
        ))
        let streamed = await waitUntil { model?.oil.checks.count == 1 }
        #expect(streamed)
        #expect(model!.oil.checks[0].levelPercent == 90)

        // The background odometer entry: the timeline then shows the
        // combined "level + mileage" row for this check.
        let latest = try #require(await dependencies!.odometerRepository.latestForVehicle(vehicleId: vehicle.id))
        #expect(latest.km == 50_000)
    }

    @Test("a reading below the log's latest does not rewind the odometer")
    func recordKeepsHigherOdometer() async throws {
        let (created, root) = makeDependencies()
        var dependencies: AppDependencies? = created
        var model: ProfileViewModel? = nil
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicle = try await seedVehicle(in: dependencies!)
        _ = try await dependencies!.odometerRepository.add(params: OdometerEntryParams(
            vehicleId: vehicle.id,
            epochDay: 20_140,
            km: 60_000,
            note: nil,
        ))
        model = ProfileViewModel(dependencies: dependencies!, vehicleId: vehicle.id)
        model!.start()
        let loaded = await waitUntil { model?.vehicle?.id == vehicle.id }
        #expect(loaded)

        model!.recordOilCheck(OilCheckInput(
            epochDay: 20_150,
            odometerKm: 50_000,
            levelPercent: 90,
        ))
        let streamed = await waitUntil { model?.oil.checks.count == 1 }
        #expect(streamed)
        let latest = try #require(await dependencies!.odometerRepository.latestForVehicle(vehicleId: vehicle.id))
        #expect(latest.km == 60_000)
    }

    // MARK: - Reminder intervals (Android setOilReminderInterval / …Km)

    @Test("the days interval streams back and turning off clears the whole config")
    func intervalDaysStream() async throws {
        let (created, root) = makeDependencies()
        var dependencies: AppDependencies? = created
        var model: ProfileViewModel? = nil
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicle = try await seedVehicle(in: dependencies!)
        model = ProfileViewModel(dependencies: dependencies!, vehicleId: vehicle.id)
        model!.start()
        let loaded = await waitUntil { model?.vehicle?.id == vehicle.id }
        #expect(loaded)
        #expect(model!.oil.intervalDays == nil)

        model!.setOilReminderInterval(14)
        let on = await waitUntil { model?.oil.intervalDays == 14 }
        #expect(on)

        // Off deletes the config row — taking the km interval with it.
        model!.setOilReminderInterval(nil)
        let off = await waitUntil { model?.oil.intervalDays == nil }
        #expect(off)
        #expect(model!.oil.intervalKm == nil)
    }

    @Test("the km interval persists only on an active reminder")
    func intervalKmStream() async throws {
        let (created, root) = makeDependencies()
        var dependencies: AppDependencies? = created
        var model: ProfileViewModel? = nil
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicle = try await seedVehicle(in: dependencies!)
        model = ProfileViewModel(dependencies: dependencies!, vehicleId: vehicle.id)
        model!.start()
        let loaded = await waitUntil { model?.vehicle?.id == vehicle.id }
        #expect(loaded)

        // No reminder row, nothing to extend — a km cadence never runs on
        // its own (the repository early-returns).
        model!.setOilReminderIntervalKm(10_000)
        try await Task.sleep(nanoseconds: 100_000_000)
        #expect(model!.oil.intervalKm == nil)

        model!.setOilReminderInterval(30)
        let daysOn = await waitUntil { model?.oil.intervalDays == 30 }
        #expect(daysOn)
        model!.setOilReminderIntervalKm(10_000)
        let kmOn = await waitUntil { model?.oil.intervalKm == 10_000 }
        #expect(kmOn)

        // Changing the days keeps the configured km interval untouched
        // (OilRepository.setReminderInterval reads the existing km).
        model!.setOilReminderInterval(7)
        let daysChanged = await waitUntil { model?.oil.intervalDays == 7 }
        #expect(daysChanged)
        #expect(model!.oil.intervalKm == 10_000)
    }

    // MARK: - Delete a check (Android deleteOilCheck)

    @Test("deleting a check removes it from the streamed history")
    func deleteCheck() async throws {
        let (created, root) = makeDependencies()
        var dependencies: AppDependencies? = created
        var model: ProfileViewModel? = nil
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicle = try await seedVehicle(in: dependencies!)
        model = ProfileViewModel(dependencies: dependencies!, vehicleId: vehicle.id)
        model!.start()
        let loaded = await waitUntil { model?.vehicle?.id == vehicle.id }
        #expect(loaded)

        model!.recordOilCheck(OilCheckInput(epochDay: 20_150, odometerKm: nil, levelPercent: 90))
        let recorded = await waitUntil { model?.oil.checks.count == 1 }
        #expect(recorded)
        let checkId = try #require(model!.oil.checks.first?.id)

        model!.deleteOilCheck(id: checkId)
        let emptied = await waitUntil { model?.oil.checks.isEmpty == true }
        #expect(emptied)
        let latest = try await dependencies!.oilRepository.latestCheckForVehicle(vehicleId: vehicle.id)
        #expect(latest == nil)
    }
}
