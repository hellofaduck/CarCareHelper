import Foundation
import SwiftUI
import Testing
@testable import CarCareHelper
import Shared

/// The insurance feature end to end: the pure form layer (validation, the
/// Android `InsuranceFormState` mirror), the row display assembly
/// (`InsuranceDisplay`) and the save/delete writes against an isolated
/// temporary Room database — the same temp-DB pattern as `PlanFormTests`.
@MainActor
struct PlanInsuranceTests {

    /// Epoch day 20_000 = 2024-10-04, the date the timeline/parts tests pin.
    private let todayEpochDay: Int64 = 20_000

    // MARK: - Fixtures

    private func entity(
        id: Int64 = 1,
        type: InsuranceType = .osago,
        customTypeLabel: String? = nil,
        insurer: String? = nil,
        policyNumber: String? = nil,
        startEpochDay: Int64? = nil,
        endEpochDay: Int64 = 20_100,
        cost: Int64? = nil,
        notes: String? = nil,
    ) -> InsuranceEntity {
        InsuranceEntity(
            id: id,
            vehicleId: 1,
            type: type,
            customTypeLabel: customTypeLabel,
            insurer: insurer,
            policyNumber: policyNumber,
            startEpochDay: startEpochDay.map { KotlinLong(longLong: $0) },
            endEpochDay: endEpochDay,
            cost: cost.map { KotlinLong(longLong: $0) },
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

    private func state(
        kind: InsuranceKind = .osago,
        customLabel: String = "",
        insurer: String = "",
        policyNumber: String = "",
        hasStartDate: Bool = false,
        startDate: Date? = nil,
        endDate: Date,
        costText: String = "",
        notes: String = "",
    ) -> InsuranceFormState {
        var form = InsuranceFormState(editing: nil)
        form.kind = kind
        form.customLabel = customLabel
        form.insurer = insurer
        form.policyNumber = policyNumber
        form.hasStartDate = hasStartDate
        form.startDate = startDate
        form.endDate = endDate
        form.costText = costText
        form.notes = notes
        return form
    }

    // MARK: - Form validation (Android InsuranceFormState.detectIssue)

    @Test("the custom kind demands a label; the fixed kinds never do")
    func customLabelValidation() throws {
        // Blank label for a custom policy fails and flags the field.
        var blank = state(kind: .custom, endDate: try #require(date(2026, 5, 1)))
        #expect(blank.validatedInput() == nil)
        #expect(blank.customLabelError)

        // Whitespace-only counts as blank (Android isBlank).
        var spaces = state(kind: .custom, customLabel: "   ", endDate: try #require(date(2026, 5, 1)))
        #expect(spaces.validatedInput() == nil)
        #expect(spaces.customLabelError)

        // A label lets it through, trimmed.
        var labeled = state(
            kind: .custom,
            customLabel: "  Touring  ",
            endDate: try #require(date(2026, 5, 1)),
        )
        let candidate = labeled.validatedInput()
        let input = try #require(candidate)
        #expect(input.customTypeLabel == "Touring")
        #expect(!labeled.customLabelError)

        // OSAGO never needs a label; its label text is dropped on save
        // (Android toInput: customTypeLabel persists only for CUSTOM).
        var fixed = state(kind: .osago, customLabel: "should not persist", endDate: try #require(date(2026, 5, 1)))
        let fixedCandidate = fixed.validatedInput()
        let fixedInput = try #require(fixedCandidate)
        #expect(fixedInput.customTypeLabel == nil)
        #expect(!fixed.customLabelError)
    }

    @Test("an armed start date must not sit after the end date; equal days pass")
    func startAfterEndValidation() throws {
        let end = try #require(date(2026, 5, 1))

        var crossed = state(hasStartDate: true, startDate: try #require(date(2026, 5, 2)), endDate: end)
        #expect(crossed.validatedInput() == nil)
        #expect(crossed.datesError)

        // Same day is fine (Android: endDay < startDay, strict).
        var sameDay = state(hasStartDate: true, startDate: try #require(date(2026, 5, 1)), endDate: end)
        let sameCandidate = sameDay.validatedInput()
        let sameInput = try #require(sameCandidate)
        #expect(sameInput.startEpochDay == sameInput.endEpochDay)
        #expect(!sameDay.datesError)

        // Unarmed start saves nothing and never errors (the blank field).
        var unarmed = state(endDate: end)
        let unarmedCandidate = unarmed.validatedInput()
        let unarmedInput = try #require(unarmedCandidate)
        #expect(unarmedInput.startEpochDay == nil)
        #expect(!unarmed.datesError)
    }

    @Test("the end date is always present — the pickers have no empty state")
    func endDayAlwaysPersists() throws {
        // Android's END_EMPTY/END_INVALID are unreachable: even a fresh form
        // carries today's picker date as the end day.
        var form = state(endDate: PartsLogic.date(todayEpochDay))
        let candidate = form.validatedInput()
        let input = try #require(candidate)
        #expect(input.endEpochDay == todayEpochDay)
        #expect(!form.datesError)
    }

    @Test("the cost is optional but must parse when present (Android toLongOrNull)")
    func costValidation() throws {
        let end = try #require(date(2026, 5, 1))

        var blank = state(endDate: end, costText: "   ")
        let blankCandidate = blank.validatedInput()
        let blankInput = try #require(blankCandidate)
        #expect(blankInput.cost == nil)
        #expect(!blank.costError)

        var digits = state(endDate: end, costText: " 9500 ")
        let digitsCandidate = digits.validatedInput()
        let digitsInput = try #require(digitsCandidate)
        #expect(digitsInput.cost == 9_500)
        #expect(!digits.costError)

        var garbage = state(endDate: end, costText: "9,5x")
        #expect(garbage.validatedInput() == nil)
        #expect(garbage.costError)
    }

    @Test("optional texts trim and blank becomes nil (Android ifBlank { null })")
    func textTrimming() throws {
        let end = try #require(date(2026, 5, 1))
        var form = state(
            insurer: "  Ingosstrakh  ",
            policyNumber: " XXX 0123456789 ",
            endDate: end,
            notes: "   ",
        )
        let candidate = form.validatedInput()
        let input = try #require(candidate)
        #expect(input.insurer == "Ingosstrakh")
        #expect(input.policyNumber == "XXX 0123456789")
        #expect(input.notes == nil)
    }

    // MARK: - Seeding (Android InsuranceFormState(initial))

    @Test("editing seeds the state and keeps the row id plus the stored dates")
    func editingSeedsState() throws {
        var form = InsuranceFormState(editing: entity(
            id: 7,
            type: .kasko,
            insurer: "Ingosstrakh",
            policyNumber: "XXX 0123456789",
            startEpochDay: 20_100,
            endEpochDay: 20_465,
            cost: 9_500,
            notes: "casco",
        ))
        let candidate = form.validatedInput()
        let input = try #require(candidate)
        #expect(input.id == 7)
        #expect(input.kind == .kasko)
        #expect(input.insurer == "Ingosstrakh")
        #expect(input.startEpochDay == 20_100)
        #expect(input.endEpochDay == 20_465)
        #expect(input.cost == 9_500)
        #expect(input.notes == "casco")
        #expect(form.hasStartDate)
        // The picker conversion is the inverse of the epoch-day recovery.
        #expect(PlanFormLogic.epochDay(from: try #require(form.startDate)) == 20_100)
        #expect(PlanFormLogic.epochDay(from: form.endDate) == 20_465)
    }

    @Test("the form title is a localized key per mode, not a verbatim string")
    func titleKeyPerMode() {
        let newForm = InsuranceFormView(editing: nil, onSave: { _ in }, onCancel: {})
        let editForm = InsuranceFormView(
            editing: entity(endEpochDay: 20_100),
            onSave: { _ in },
            onCancel: {},
            onDelete: {},
        )
        // The explicit LocalizedStringKey element type only compiles while
        // titleKey really is a LocalizedStringKey — the verbatim-Text trap.
        let keys: [LocalizedStringKey] = [newForm.titleKey, editForm.titleKey]
        #expect(keys[0] == "insurance_form_title_new")
        #expect(keys[1] == "insurance_form_title_edit")
    }

    // MARK: - Row display (Android InsuranceListItem + InsuranceDaysBadge)

    @Test("the display name prefers the custom label and falls back to the kind key")
    func displayName() {
        // Fixed kinds localize their own keys.
        #expect(InsuranceDisplay.displayName(entity(type: .osago)) == TimelineFormatters.localizedLabel("insurance_type_osago"))
        #expect(InsuranceDisplay.displayName(entity(type: .kasko)) == TimelineFormatters.localizedLabel("insurance_type_kasko"))
        // Custom with a label shows the label verbatim.
        #expect(InsuranceDisplay.displayName(entity(
            type: .custom,
            customTypeLabel: "Touring",
            endEpochDay: 20_100,
        )) == "Touring")
        // Custom with a blank label falls back to the generic «Other» key.
        #expect(InsuranceDisplay.displayName(entity(
            type: .custom,
            customTypeLabel: "   ",
            endEpochDay: 20_100,
        )) == TimelineFormatters.localizedLabel("insurance_type_custom"))
    }

    @Test("the details line joins the non-blank segments with separators")
    func detailsLineSegments() throws {
        let withEverything = InsuranceDisplay.detailsLine(entity(
            insurer: "Ingosstrakh",
            policyNumber: "XXX 0123456789",
            endEpochDay: 20_548,
        ))
        #expect(withEverything.contains("Ingosstrakh"))
        #expect(withEverything.contains("XXX 0123456789"))
        #expect(withEverything.contains(TimelineFormatters.dayText(20_548)))

        // Blank insurer/number drop out; the until segment always stays.
        let minimal = InsuranceDisplay.detailsLine(entity(insurer: "   ", endEpochDay: 20_000))
        #expect(!minimal.contains("   "))
        #expect(minimal.contains(TimelineFormatters.dayText(20_000)))
    }

    @Test("the badge buckets tighten at 3/14/30 days and expire below zero")
    func urgencyBuckets() {
        // expired: any negative count.
        #expect(InsuranceDisplay.urgency(endEpochDay: todayEpochDay - 1, todayEpochDay: todayEpochDay) == .expired)
        // ≤3 days: immediate.
        #expect(InsuranceDisplay.urgency(endEpochDay: todayEpochDay, todayEpochDay: todayEpochDay) == .immediate)
        #expect(InsuranceDisplay.urgency(endEpochDay: todayEpochDay + 3, todayEpochDay: todayEpochDay) == .immediate)
        // ≤14: soon.
        #expect(InsuranceDisplay.urgency(endEpochDay: todayEpochDay + 4, todayEpochDay: todayEpochDay) == .soon)
        #expect(InsuranceDisplay.urgency(endEpochDay: todayEpochDay + 14, todayEpochDay: todayEpochDay) == .soon)
        // ≤30: this month.
        #expect(InsuranceDisplay.urgency(endEpochDay: todayEpochDay + 15, todayEpochDay: todayEpochDay) == .thisMonth)
        #expect(InsuranceDisplay.urgency(endEpochDay: todayEpochDay + 30, todayEpochDay: todayEpochDay) == .thisMonth)
        // Beyond: calm.
        #expect(InsuranceDisplay.urgency(endEpochDay: todayEpochDay + 31, todayEpochDay: todayEpochDay) == .calm)

        // The label decision: «Overdue» only below zero (Android
        // PlanBadges.kt:107-112), the live count otherwise.
        #expect(InsuranceDisplay.isOverdueBadge(endEpochDay: todayEpochDay - 1, todayEpochDay: todayEpochDay))
        #expect(!InsuranceDisplay.isOverdueBadge(endEpochDay: todayEpochDay, todayEpochDay: todayEpochDay))
    }

    // MARK: - Save / delete round-trips (Android PlanViewModel saveInsurance
    // / deleteInsurance) — the PlanFormTests temp-DB pattern.

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-plan-insurance-tests-\(UUID().uuidString)", isDirectory: true)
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

    private func makeModel() -> (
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

    @Test("saveInsurance creates a row, an edit with the same id updates it in place")
    func saveCreatesAndEdits() async throws {
        let (dependencies, model, root) = makeModel()
        defer {
            model.stop()
            try? FileManager.default.removeItem(at: root)
        }
        let vehicleId = try await seedVehicle(in: dependencies, name: "Daily")
        model.start()
        let selected = await waitUntil { model.selectedVehicleId == vehicleId }
        #expect(selected)

        model.saveInsurance(InsuranceFormInput(
            id: 0,
            kind: .osago,
            customTypeLabel: nil,
            insurer: "Ingosstrakh",
            policyNumber: "XXX 0123456789",
            startEpochDay: 20_100,
            endEpochDay: 20_465,
            cost: 9_500,
            notes: nil,
        ))
        let created = await waitUntil { model.insurances.count == 1 }
        #expect(created)
        #expect(model.insurances[0].type == InsuranceType.osago)
        #expect(model.insurances[0].insurer == "Ingosstrakh")
        #expect(model.insurances[0].endEpochDay == 20_465)
        let boxedStart = model.insurances[0].startEpochDay
        #expect(boxedStart.map { $0.int64Value } == 20_100)
        let boxedCost = model.insurances[0].cost
        #expect(boxedCost.map { $0.int64Value } == 9_500)
        let rowId = model.insurances[0].id
        #expect(rowId > 0)

        // The edit targets the same row — no copy.
        model.saveInsurance(InsuranceFormInput(
            id: rowId,
            kind: .custom,
            customTypeLabel: "Touring",
            insurer: "Renewed",
            policyNumber: nil,
            startEpochDay: nil,
            endEpochDay: 20_830,
            cost: nil,
            notes: "renewed",
        ))
        let edited = await waitUntil {
            model.insurances.count == 1 && model.insurances[0].insurer == "Renewed"
        }
        #expect(edited)
        #expect(model.insurances[0].id == rowId)
        #expect(model.insurances[0].type == InsuranceType.custom)
        #expect(model.insurances[0].customTypeLabel == "Touring")
        let editedStart = model.insurances[0].startEpochDay
        #expect(editedStart == nil)
        #expect(model.insurances[0].endEpochDay == 20_830)
    }

    @Test("deleteInsurance removes the row; switching vehicles clears and restores the section")
    func deleteAndVehicleSwitch() async throws {
        let (dependencies, model, root) = makeModel()
        defer {
            model.stop()
            try? FileManager.default.removeItem(at: root)
        }
        let firstId = try await seedVehicle(in: dependencies, name: "Alpha")
        let secondId = try await seedVehicle(in: dependencies, name: "Beta")
        model.start()
        let selected = await waitUntil { model.selectedVehicleId == firstId }
        #expect(selected)

        model.saveInsurance(InsuranceFormInput(
            id: 0,
            kind: .kasko,
            customTypeLabel: nil,
            insurer: "Alpha insurer",
            policyNumber: nil,
            startEpochDay: nil,
            endEpochDay: todayEpochDay + 12,
            cost: nil,
            notes: nil,
        ))
        let created = await waitUntil { model.insurances.count == 1 }
        #expect(created)
        let rowId = model.insurances[0].id

        model.deleteInsurance(id: rowId)
        let purged = await waitUntil { model.insurances.isEmpty }
        #expect(purged)
        let all = try await dependencies.insuranceRepository.getAll()
        #expect(all.isEmpty)

        // Beta has no policies: the per-vehicle stream must not show Alpha's
        // (already deleted) row — and the section state travels per car.
        model.saveInsurance(InsuranceFormInput(
            id: 0,
            kind: .osago,
            customTypeLabel: nil,
            insurer: "Second insurer",
            policyNumber: nil,
            startEpochDay: nil,
            endEpochDay: todayEpochDay + 40,
            cost: nil,
            notes: nil,
        ))
        let recreated = await waitUntil { model.insurances.count == 1 }
        #expect(recreated)

        model.selectVehicle(secondId)
        let cleared = await waitUntil { model.insurances.isEmpty }
        #expect(cleared)

        model.selectVehicle(firstId)
        let restored = await waitUntil {
            model.insurances.count == 1 && model.insurances[0].insurer == "Second insurer"
        }
        #expect(restored)
    }
}
