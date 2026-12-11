import Foundation
import SwiftUI
import Testing
@testable import CarCareHelper
import Shared

/// The plan mutations end to end: the pure form layer (validation, the
/// DatePicker ⇄ epoch-day conversion, the replan math, the cancelled-row
/// assembly) and the save/cancel/done/delete writes against an isolated
/// temporary Room database — the same temp-DB pattern as
/// `PlanViewModelTests` — plus the cancelled-section stream semantics.
@MainActor
struct PlanFormTests {

    // MARK: - Fixtures

    /// Epoch day 20_000 = 2024-10-04, the date the timeline/parts tests pin.
    private let todayEpochDay: Int64 = 20_000

    private func entity(
        id: Int64,
        title: String = "Plan",
        presetId: Int64? = nil,
        dueEpochDay: Int64? = nil,
        dueKm: Int32? = nil,
        status: PlannedMaintenanceStatus = .planned,
        notes: String? = nil,
    ) -> PlannedMaintenanceEntity {
        PlannedMaintenanceEntity(
            id: id,
            vehicleId: 1,
            presetId: presetId.map { KotlinLong(longLong: $0) },
            title: title,
            dueEpochDay: dueEpochDay.map { KotlinLong(longLong: $0) },
            dueKm: dueKm.map { KotlinInt(int: $0) },
            status: status,
            notes: notes,
        )
    }

    /// A wall-clock date in the calendar the form logic defaults to
    /// (.current), so the epoch-day decomposition sees what the picker sees.
    private func date(
        _ year: Int,
        _ month: Int,
        _ day: Int,
        hour: Int = 12,
    ) -> Date? {
        var components = DateComponents()
        components.year = year
        components.month = month
        components.day = day
        components.hour = hour
        var gregorian = Calendar(identifier: .gregorian)
        gregorian.timeZone = Calendar.current.timeZone
        return gregorian.date(from: components)
    }

    // MARK: - Form validation (Android PlanFormState.input, PlanFormDialog.kt:58-73)

    @Test("a blank title fails validation and flags the field")
    func blankTitleFailsValidation() {
        var state = PlanFormState(editing: nil)
        state.title = "   "
        #expect(state.validatedInput() == nil)
        #expect(state.titleError)
    }

    @Test("a minimal valid plan trims the title and drops the empty optionals")
    func minimalValidInput() throws {
        var state = PlanFormState(editing: nil)
        state.title = "  Oil change  "
        state.notes = "   "
        // #require cannot wrap the mutating validatedInput call itself —
        // stage the result, then unwrap.
        let candidate = state.validatedInput()
        let input = try #require(candidate)
        #expect(input == PlanFormInput(
            id: 0,
            title: "Oil change",
            presetId: nil,
            dueEpochDay: nil,
            dueKm: nil,
            notes: nil,
        ))
    }

    @Test("the due km is optional but must parse when present")
    func dueKmValidation() throws {
        // Blank — no km, no error.
        var blank = PlanFormState(editing: nil)
        blank.title = "Plan"
        blank.dueKmText = "   "
        let blankCandidate = blank.validatedInput()
        let blankInput = try #require(blankCandidate)
        #expect(blankInput.dueKm == nil)
        #expect(!blank.dueKmError)

        // Digits parse (Android toIntOrNull parity, negatives included);
        // grouping spaces inside the number are not digits.
        var digits = PlanFormState(editing: nil)
        digits.title = "Plan"
        digits.dueKmText = " 104 500 "
        #expect(digits.validatedInput() == nil)
        #expect(digits.dueKmError)
        digits.dueKmText = "104500"
        let digitsCandidate = digits.validatedInput()
        let digitsInput = try #require(digitsCandidate)
        #expect(digitsInput.dueKm == 104_500)
        #expect(!digits.dueKmError)

        var negative = PlanFormState(editing: nil)
        negative.title = "Plan"
        negative.dueKmText = "-5"
        let negativeCandidate = negative.validatedInput()
        let negativeInput = try #require(negativeCandidate)
        #expect(negativeInput.dueKm == -5)

        // Garbage flags the field and blocks the save.
        var garbage = PlanFormState(editing: nil)
        garbage.title = "Plan"
        garbage.dueKmText = "12x"
        #expect(garbage.validatedInput() == nil)
        #expect(garbage.dueKmError)
    }

    @Test("editing seeds the state and keeps the row id plus the preset link")
    func editingInputKeepsIdAndPreset() throws {
        var state = PlanFormState(editing: entity(
            id: 7,
            title: "Brake pads",
            presetId: 3,
            dueEpochDay: 20_010,
            dueKm: 60_000,
            notes: " front axle ",
        ))
        let candidate = state.validatedInput()
        let input = try #require(candidate)
        #expect(input.id == 7)
        #expect(input.title == "Brake pads")
        #expect(input.presetId == 3)
        #expect(input.dueEpochDay == 20_010)
        #expect(input.dueKm == 60_000)
        #expect(input.notes == "front axle")
        #expect(state.hasDueDate)
    }

    // MARK: - Title keys (the verbatim-Text trap guard)

    @Test("the plan form title is a localized key per mode, not a verbatim string")
    func titleKeyPerMode() {
        let newForm = PlanFormView(editing: nil, presets: [], onSave: { _ in }, onCancel: {})
        let editForm = PlanFormView(
            editing: entity(id: 7),
            presets: [],
            onSave: { _ in },
            onCancel: {},
        )
        // The explicit LocalizedStringKey element type only compiles while
        // titleKey really is a LocalizedStringKey — the literal ternary this
        // shipped with inferred String and rendered the raw key verbatim.
        let keys: [LocalizedStringKey] = [newForm.titleKey, editForm.titleKey]
        #expect(keys[0] == "plan_form_title")
        #expect(keys[1] == "plan_form_edit_title")
    }

    // MARK: - DatePicker ⇄ epoch day (inverse of TimelineFormatters.date)

    @Test("the picker conversion is the inverse of the timeline's date recovery")
    func epochDayRoundTrip() {
        for day: Int64 in [0, 1, 100, 20_000, 20_548, 30_000, 40_000] {
            guard let restored = PlanFormLogic.date(fromEpochDay: day) else {
                Issue.record("date recovery failed for epoch day \(day)")
                continue
            }
            #expect(PlanFormLogic.epochDay(from: restored) == day)
        }
    }

    @Test("2026-04-05 is epoch day 20548 regardless of the time of day")
    func fixedCalendarDay() throws {
        let noon = try #require(date(2026, 4, 5))
        #expect(PlanFormLogic.epochDay(from: noon) == 20_548)
        let lateEvening = try #require(date(2026, 4, 5, hour: 23))
        #expect(PlanFormLogic.epochDay(from: lateEvening) == 20_548)
        let midnight = try #require(date(2026, 4, 5, hour: 0))
        #expect(PlanFormLogic.epochDay(from: midnight) == 20_548)
    }

    @Test("the armed form date lands in the input as the row's epoch day")
    func formCarriesThePickedDay() throws {
        var state = PlanFormState(editing: nil)
        state.title = "Plan"
        state.hasDueDate = true
        state.dueDate = try #require(date(2026, 4, 5))
        let armedCandidate = state.validatedInput()
        let input = try #require(armedCandidate)
        #expect(input.dueEpochDay == 20_548)

        state.hasDueDate = false
        let unarmedCandidate = state.validatedInput()
        let unarmed = try #require(unarmedCandidate)
        #expect(unarmed.dueEpochDay == nil)
    }

    // MARK: - Replan math (Android PlanReplan.kt:21-27)

    @Test("a plan finished early keeps its remaining lead, one finished late mirrors its overdue span")
    func replannedDueEpochDay() {
        #expect(PlanLogic.replannedDueEpochDay(dueEpochDay: 20_010, todayEpochDay: 20_000) == 20_020)
        #expect(PlanLogic.replannedDueEpochDay(dueEpochDay: 19_990, todayEpochDay: 20_000) == 20_010)
        #expect(PlanLogic.replannedDueEpochDay(dueEpochDay: 20_000, todayEpochDay: 20_000) == 20_000)
        #expect(PlanLogic.replannedDueEpochDay(dueEpochDay: nil, todayEpochDay: 20_000) == nil)
    }

    @Test("the due km shifts against the current odometer and drops without an anchor")
    func replannedDueKm() {
        #expect(PlanLogic.replannedDueKm(dueKm: 10_000, currentOdometerKm: 12_000) == 14_000)
        #expect(PlanLogic.replannedDueKm(dueKm: 15_000, currentOdometerKm: 12_000) == 18_000)
        #expect(PlanLogic.replannedDueKm(dueKm: 12_000, currentOdometerKm: 12_000) == 12_000)
        #expect(PlanLogic.replannedDueKm(dueKm: nil, currentOdometerKm: 12_000) == nil)
        #expect(PlanLogic.replannedDueKm(dueKm: 10_000, currentOdometerKm: nil) == nil)
    }

    // MARK: - Cancelled-row assembly

    @Test("cancelled rows keep the repository order and carry the due line, no badge")
    func cancelledRowAssembly() {
        let rows = PlanLogic.cancelledRows(from: [
            entity(id: 2, title: "Second", dueEpochDay: 20_100),
            entity(id: 5, title: "Fifth", dueKm: 90_000),
            entity(id: 9, title: "Ninth"),
        ])
        #expect(rows.map(\.id) == [2, 5, 9])
        #expect(rows.map(\.entity.title) == ["Second", "Fifth", "Ninth"])
        #expect(rows[0].dueLine == .date(20_100))
        #expect(rows[1].dueLine == .kilometers(90_000))
        #expect(rows[2].dueLine == .none)
    }

    // MARK: - Temp-DB helpers (the PlanViewModelTests pattern)

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-plan-form-tests-\(UUID().uuidString)", isDirectory: true)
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

    private func seedPlan(
        in dependencies: AppDependencies,
        vehicleId: Int64,
        title: String,
        dueEpochDay: Int64? = nil,
        dueKm: Int32? = nil,
    ) async throws -> Int64 {
        let id = try await dependencies.plannedMaintenanceRepository.save(
            params: PlannedMaintenanceParams(
                id: 0,
                vehicleId: vehicleId,
                presetId: nil,
                title: title,
                dueEpochDay: dueEpochDay.map { KotlinLong(longLong: $0) },
                dueKm: dueKm.map { KotlinInt(int: $0) },
                status: .planned,
                notes: nil,
            )
        )
        return id.int64Value
    }

    private func makeModel() throws -> (
        AppDependencies,
        PlanViewModel,
        URL,
    ) {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        let dependencies = AppDependencies(databaseURL: dbURL)
        let model = PlanViewModel(dependencies: dependencies, selection: SelectionStoreFixtures.ephemeral())
        return (dependencies, model, root)
    }

    // MARK: - Save / edit (Android PlanViewModel.savePlan)

    @Test("savePlan creates a row, an edit with the same id updates it in place")
    func saveCreatesAndEdits() async throws {
        let (dependencies, model, root) = try makeModel()
        defer {
            model.stop()
            try? FileManager.default.removeItem(at: root)
        }
        let vehicleId = try await seedVehicle(in: dependencies, name: "Daily")
        model.start()
        let selected = await waitUntil { model.selectedVehicleId == vehicleId }
        #expect(selected)

        model.savePlan(PlanFormInput(
            id: 0,
            title: "Oil change",
            presetId: nil,
            dueEpochDay: todayEpochDay + 10,
            dueKm: nil,
            notes: "5W-30",
        ))
        let created = await waitUntil { model.cards.count == 1 }
        #expect(created)
        #expect(model.cards[0].entity.title == "Oil change")
        #expect(model.cards[0].entity.status == .planned)
        #expect(model.cards[0].entity.notes == "5W-30")
        let rowId = model.cards[0].entity.id
        #expect(rowId > 0)

        // The edit targets the same row — no copy.
        model.savePlan(PlanFormInput(
            id: rowId,
            title: "Oil change, long life",
            presetId: nil,
            dueEpochDay: todayEpochDay + 20,
            dueKm: nil,
            notes: nil,
        ))
        let edited = await waitUntil {
            model.cards.count == 1
                && model.cards[0].entity.title == "Oil change, long life"
                && model.cards[0].entity.dueEpochDay.map { $0.int64Value } == todayEpochDay + 20
        }
        #expect(edited)
        #expect(model.cards[0].entity.id == rowId)
        #expect(model.cards[0].entity.status == .planned)
    }

    // MARK: - Cancel → hidden section (Android cancelPlan + the cancelled stream)

    @Test("cancelPlan moves the row out of the open list into the hidden cancelled section intact")
    func cancelMovesRowToHiddenSection() async throws {
        let (dependencies, model, root) = try makeModel()
        defer {
            model.stop()
            try? FileManager.default.removeItem(at: root)
        }
        let vehicleId = try await seedVehicle(in: dependencies, name: "Daily")
        let firstId = try await seedPlan(
            in: dependencies,
            vehicleId: vehicleId,
            title: "Old oil",
            dueEpochDay: todayEpochDay - 3,
        )
        let secondId = try await seedPlan(
            in: dependencies,
            vehicleId: vehicleId,
            title: "Cabin filter",
            dueEpochDay: todayEpochDay + 14,
            dueKm: 90_000,
        )
        model.start()
        let loaded = await waitUntil { model.cards.count == 2 }
        #expect(loaded)

        model.cancelPlan(id: firstId)
        let hidden = await waitUntil {
            model.cards.count == 1 && model.cancelledRows.count == 1
        }
        #expect(hidden)
        #expect(model.cards[0].entity.id == secondId)
        // The cancelled row keeps what the user entered — cancel is not a delete.
        #expect(model.cancelledRows[0].id == firstId)
        #expect(model.cancelledRows[0].entity.title == "Old oil")
        #expect(model.cancelledRows[0].entity.status == .cancelled)
        #expect(model.cancelledRows[0].dueLine == .date(todayEpochDay - 3))

        // A second cancel lands in repository (id) order after the first.
        model.cancelPlan(id: secondId)
        let bothHidden = await waitUntil { model.cancelledRows.count == 2 && model.cards.isEmpty }
        #expect(bothHidden)
        #expect(model.cancelledRows.map(\.id) == [firstId, secondId])
    }

    // MARK: - Done (Android finishPlan + PlanReplan)

    @Test("done without replan marks the row DONE and touches nothing else")
    func doneWithoutReplan() async throws {
        let (dependencies, model, root) = try makeModel()
        defer {
            model.stop()
            try? FileManager.default.removeItem(at: root)
        }
        let vehicleId = try await seedVehicle(in: dependencies, name: "Daily")
        let rowId = try await seedPlan(
            in: dependencies,
            vehicleId: vehicleId,
            title: "Wiper blades",
            dueEpochDay: todayEpochDay + 5,
        )
        model.start()
        let loaded = await waitUntil { model.cards.count == 1 }
        #expect(loaded)

        model.finishPlan(id: rowId, replan: false)
        let gone = await waitUntil { model.cards.isEmpty && model.cancelledRows.isEmpty }
        #expect(gone)
        // The row survives as DONE (done plans are not listed) — no copy was made.
        let all = try await dependencies.plannedMaintenanceRepository.getAll()
        #expect(all.count == 1)
        // Entity fields are native Int64 here (non-null Kotlin Long maps
        // to Int64; only the nullable ones stay boxed KotlinLong).
        #expect(all[0].id == rowId)
        #expect(all[0].status == .done)
    }

    @Test("done with replan marks the row DONE and inserts one PLANNED copy one horizon later")
    func doneWithReplan() async throws {
        let (dependencies, model, root) = try makeModel()
        defer {
            model.stop()
            try? FileManager.default.removeItem(at: root)
        }
        let vehicleId = try await seedVehicle(in: dependencies, name: "Daily")
        try await dependencies.odometerRepository.add(
            params: OdometerEntryParams(
                vehicleId: vehicleId,
                epochDay: PartsLogic.todayEpochDay() - 10,
                km: 50_000,
                note: nil,
            )
        )
        // The replan horizon measures against the REAL today (Android:
        // LocalDate.now() inside finishPlan) — not against the fixture day.
        let realToday = PartsLogic.todayEpochDay()
        let rowId = try await seedPlan(
            in: dependencies,
            vehicleId: vehicleId,
            title: "Brake pads",
            dueEpochDay: realToday + 10,
            dueKm: 100_000,
        )
        model.start()
        // The replan anchor must be streamed in before «Done» fires.
        let loaded = await waitUntil {
            model.latestOdometerKm == 50_000 && model.cards.count == 1
        }
        #expect(loaded)

        model.finishPlan(id: rowId, replan: true)
        let copied = await waitUntil {
            model.cards.count == 1 && model.cards[0].entity.id != rowId
        }
        #expect(copied)
        let copy = model.cards[0].entity
        #expect(copy.title == "Brake pads")
        #expect(copy.status == .planned)
        // Early finish (due today+10 vs today): new due = due + (due - today).
        #expect(copy.dueEpochDay.map { $0.int64Value } == realToday + 20)
        #expect(copy.dueKm.map { $0.intValue } == 150_000)

        // Exactly two rows: the finished one DONE, the copy PLANNED.
        let all = try await dependencies.plannedMaintenanceRepository.getAll()
        #expect(all.count == 2)
        #expect(all.contains { $0.id == rowId && $0.status == .done })
        #expect(all.contains { $0.status == .planned && $0.title == "Brake pads" })
    }

    // MARK: - Delete (Android deletePlan)

    @Test("delete removes a cancelled row outright from the hidden section")
    func deleteRemovesCancelledRow() async throws {
        let (dependencies, model, root) = try makeModel()
        defer {
            model.stop()
            try? FileManager.default.removeItem(at: root)
        }
        let vehicleId = try await seedVehicle(in: dependencies, name: "Daily")
        let rowId = try await seedPlan(
            in: dependencies,
            vehicleId: vehicleId,
            title: "Cancelled idea",
        )
        model.start()
        let loaded = await waitUntil { model.cards.count == 1 }
        #expect(loaded)

        model.cancelPlan(id: rowId)
        let hidden = await waitUntil { model.cancelledRows.count == 1 }
        #expect(hidden)

        model.deletePlan(id: rowId)
        let purged = await waitUntil { model.cancelledRows.isEmpty }
        #expect(purged)
        let all = try await dependencies.plannedMaintenanceRepository.getAll()
        #expect(all.isEmpty)
    }

    // MARK: - Hidden section vs vehicle switch

    @Test("switching vehicles clears the hidden section, switching back restores it")
    func vehicleSwitchClearsAndRestoresCancelledRows() async throws {
        let (dependencies, model, root) = try makeModel()
        defer {
            model.stop()
            try? FileManager.default.removeItem(at: root)
        }
        let firstId = try await seedVehicle(in: dependencies, name: "Alpha")
        let secondId = try await seedVehicle(in: dependencies, name: "Beta")
        let cancelledId = try await seedPlan(
            in: dependencies,
            vehicleId: firstId,
            title: "Alpha cancelled",
        )
        try await dependencies.plannedMaintenanceRepository.setStatus(
            id: cancelledId,
            status: .cancelled,
        )
        try await seedPlan(
            in: dependencies,
            vehicleId: secondId,
            title: "Beta planned",
        )

        model.start()
        let loaded = await waitUntil {
            model.selectedVehicleId == firstId && model.cancelledRows.count == 1
        }
        #expect(loaded)
        #expect(model.cards.isEmpty)

        model.selectVehicle(secondId)
        let cleared = await waitUntil { model.cancelledRows.isEmpty && model.cards.count == 1 }
        #expect(cleared)

        model.selectVehicle(firstId)
        let restored = await waitUntil {
            model.cancelledRows.count == 1 && model.cancelledRows[0].entity.title == "Alpha cancelled"
        }
        #expect(restored)
        #expect(model.cards.isEmpty)
    }
}
