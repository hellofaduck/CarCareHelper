import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// The «Time to change the oil» proposal: the dismissal visibility rule (the
/// verbatim port of Android `isOilProposalHidden`), the pure evaluator
/// assembly (`PlanLogic.oilProposal` — Android
/// `OilPlanProposalViewModel.cardFor`), the card's due-line shapes and the
/// proposal stream against an isolated temporary Room database — the same
/// temp-DB pattern as `PlanFormTests`.
@MainActor
struct PlanOilProposalTests {

    /// Epoch day 20_000 = 2024-10-04, the date the timeline/parts tests pin.
    private let todayEpochDay: Int64 = 20_000

    // MARK: - Visibility rule (Android isOilProposalHidden,
    // settings/OilProposalDismissalStore.kt:102-109)

    @Test("without any dismissal the card is visible")
    func visibleWithoutDismissal() {
        #expect(!PlanLogic.isOilProposalHidden(
            dismissedWindowKey: nil,
            snoozeUntilEpochDay: nil,
            proposalWindowKey: "19930|",
            todayEpochDay: todayEpochDay,
        ))
    }

    @Test("Hide keeps the card quiet while the window is the dismissed one")
    func hidePerWindow() {
        // The stored window key matches — hidden.
        #expect(PlanLogic.isOilProposalHidden(
            dismissedWindowKey: "19930|",
            snoozeUntilEpochDay: nil,
            proposalWindowKey: "19930|",
            todayEpochDay: todayEpochDay,
        ))
        // A materially changed window (fresh check → new due day) re-arms the
        // card: the dismissal does NOT follow the proposal forever.
        #expect(!PlanLogic.isOilProposalHidden(
            dismissedWindowKey: "19930|",
            snoozeUntilEpochDay: nil,
            proposalWindowKey: "19960|",
            todayEpochDay: todayEpochDay,
        ))
    }

    @Test("Postpone keeps the card quiet through the chosen day, inclusive")
    func snoozeThroughTheDay() {
        // Snoozed through today (today counts as a choice): hidden.
        #expect(PlanLogic.isOilProposalHidden(
            dismissedWindowKey: nil,
            snoozeUntilEpochDay: todayEpochDay,
            proposalWindowKey: "19930|",
            todayEpochDay: todayEpochDay,
        ))
        // The day after the chosen date the card returns.
        #expect(!PlanLogic.isOilProposalHidden(
            dismissedWindowKey: nil,
            snoozeUntilEpochDay: todayEpochDay - 1,
            proposalWindowKey: "19930|",
            todayEpochDay: todayEpochDay,
        ))
    }

    @Test("the snooze outranks window changes; an expired one falls back to the window rule")
    func snoozeOutranksWindow() {
        // Snoozed through today even though the window changed meanwhile —
        // a new due day must not bring the card back before the chosen date.
        #expect(PlanLogic.isOilProposalHidden(
            dismissedWindowKey: "19930|",
            snoozeUntilEpochDay: todayEpochDay,
            proposalWindowKey: "19960|",
            todayEpochDay: todayEpochDay,
        ))
        // Expired snooze: the (changed, hence not dismissed) window shows.
        #expect(!PlanLogic.isOilProposalHidden(
            dismissedWindowKey: "19930|",
            snoozeUntilEpochDay: todayEpochDay - 1,
            proposalWindowKey: "19960|",
            todayEpochDay: todayEpochDay,
        ))
        // Expired snooze over a STILL-dismissed window stays quiet.
        #expect(PlanLogic.isOilProposalHidden(
            dismissedWindowKey: "19960|",
            snoozeUntilEpochDay: todayEpochDay - 1,
            proposalWindowKey: "19960|",
            todayEpochDay: todayEpochDay,
        ))
    }

    // MARK: - Evaluator assembly (Android OilPlanProposalViewModel.cardFor)

    @Test("a due days cadence proposes last check + interval, keyed as \"<day>|<km>\"")
    func proposalFromDaysCadence() throws {
        let proposal = try #require(PlanLogic.oilProposal(
            vehicleId: 1,
            lastCheckEpochDay: 19_900,
            intervalDays: 30,
            lastCheckKm: 90_000,
            currentKm: 100_000,
            todayEpochDay: todayEpochDay,
        ))
        #expect(proposal.dueEpochDay == 19_930)
        // The Android proposal VM leaves the km interval out of the input —
        // the card is day-driven there, and the port mirrors that verbatim.
        #expect(proposal.dueKm == nil)
        #expect(proposal.windowKey == "19930|")
        #expect(proposal.dueLine == .date(19_930))
        #expect(proposal.vehicleId == 1)
    }

    @Test("the km interval drives the due km when it is passed in")
    func proposalWithKmInterval() throws {
        let proposal = try #require(PlanLogic.oilProposal(
            vehicleId: 1,
            lastCheckEpochDay: 19_900,
            intervalDays: 30,
            lastCheckKm: 90_000,
            intervalKm: 10_000,
            currentKm: 100_000,
            todayEpochDay: todayEpochDay,
        ))
        #expect(proposal.dueEpochDay == 19_930)
        #expect(proposal.dueKm == 100_000)
        // "<dueEpochDay>|<dueKm>" (OilPlanProposal.kt:33) — nil pieces
        // collapse to the empty string on their side of the bar.
        #expect(proposal.windowKey == "19930|100000")
        #expect(proposal.dueLine == .dateAndKilometers(19_930, 100_000))
    }

    @Test("an untracked cadence never proposes")
    func untrackedProducesNothing() {
        // No interval configured — nothing to count against.
        #expect(PlanLogic.oilProposal(
            vehicleId: 1,
            lastCheckEpochDay: 19_900,
            intervalDays: nil,
            lastCheckKm: 90_000,
            currentKm: 100_000,
            todayEpochDay: todayEpochDay,
        ) == nil)
        // The interval exists but no check anchors it (Android: no check →
        // no oil reminder at all, ReminderEngine.kt:162-171).
        #expect(PlanLogic.oilProposal(
            vehicleId: 1,
            lastCheckEpochDay: nil,
            intervalDays: 30,
            lastCheckKm: nil,
            currentKm: 100_000,
            todayEpochDay: todayEpochDay,
        ) == nil)
    }

    @Test("a quiet cadence (below 80% of the interval) does not propose yet")
    func quietCadenceStaysSilent() {
        // 10 of 30 days elapsed ≈ 0.33 — under the approaching cut, so the
        // engine produces no reminder and there is no proposal.
        #expect(PlanLogic.oilProposal(
            vehicleId: 1,
            lastCheckEpochDay: todayEpochDay - 10,
            intervalDays: 30,
            lastCheckKm: nil,
            currentKm: 0,
            todayEpochDay: todayEpochDay,
        ) == nil)
        // Exactly at 80% the proposal fires (ReminderEngine.oilThreshold).
        let approaching = PlanLogic.oilProposal(
            vehicleId: 1,
            lastCheckEpochDay: todayEpochDay - 24,
            intervalDays: 30,
            lastCheckKm: nil,
            currentKm: 0,
            todayEpochDay: todayEpochDay,
        )
        #expect(approaching != nil)
    }

    // MARK: - Due-line shapes (Android oilProposalDueText)

    @Test("the due text covers date, km, both and nothing")
    func dueTextShapes() {
        // Neither dimension — no due line at all (Android returns null).
        #expect(OilProposalFormatters.dueText(.none) == nil)
        // The localized shapes: the date text carries the formatted day, the
        // km text the grouped number, "both" joins them in that order.
        let day = OilProposalFormatters.dueText(.date(19_930))
        #expect(day?.contains(TimelineFormatters.dayText(19_930)) == true)
        let km = OilProposalFormatters.dueText(.kilometers(130_000))
        #expect(km?.contains(PartsFormatters.groupedNumber(130_000)) == true)
        let both = OilProposalFormatters.dueText(.dateAndKilometers(19_930, 130_000))
        #expect(both?.contains(TimelineFormatters.dayText(19_930)) == true)
        #expect(both?.contains(PartsFormatters.groupedNumber(130_000)) == true)
    }

    // MARK: - Proposal stream + create action — temp-DB round-trips
    // (the PlanFormTests pattern).

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-plan-oil-tests-\(UUID().uuidString)", isDirectory: true)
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

    @Test("the proposal stream follows the oil picture: due → dismissed interval → due again")
    func proposalStreamFollowsTheOverview() async throws {
        let (dependencies, model, root) = makeModel()
        defer {
            model.stop()
            try? FileManager.default.removeItem(at: root)
        }
        let vehicleId = try await seedVehicle(in: dependencies, name: "Daily")
        // Real today — the stream rebuilds use PartsLogic.todayEpochDay().
        let realToday = PartsLogic.todayEpochDay()
        try await dependencies.oilRepository.recordCheck(params: OilCheckParams(
            vehicleId: vehicleId,
            epochDay: realToday - 30,
            odometerKm: KotlinInt(int: 100_000),
            levelPercent: 80,
        ))
        try await dependencies.odometerRepository.add(params: OdometerEntryParams(
            vehicleId: vehicleId,
            epochDay: realToday - 5,
            km: 105_000,
            note: nil,
        ))
        model.start()
        let selected = await waitUntil { model.selectedVehicleId == vehicleId }
        #expect(selected)
        // Without the interval the cadence is untracked — no proposal (the
        // state starts nil and stays nil: the strong signals are the
        // transitions below).
        #expect(model.oilProposal == nil)

        // 30-day interval over a 30-day-old check: due, one horizon later.
        try await dependencies.oilRepository.setReminderInterval(
            vehicleId: vehicleId,
            intervalDays: KotlinInt(int: 30),
        )
        let proposed = await waitUntil { model.oilProposal != nil }
        #expect(proposed)
        #expect(model.oilProposal?.dueEpochDay == realToday)
        #expect(model.oilProposal?.windowKey == "\(realToday)|")

        // Turning the reminder off drops the proposal again — the overview
        // stream re-emits and the rebuild clears the card state.
        try await dependencies.oilRepository.setReminderInterval(vehicleId: vehicleId, intervalDays: nil)
        let dropped = await waitUntil { model.oilProposal == nil }
        #expect(dropped)

        // Back on — the proposal returns with the same window.
        try await dependencies.oilRepository.setReminderInterval(
            vehicleId: vehicleId,
            intervalDays: KotlinInt(int: 30),
        )
        let returned = await waitUntil { model.oilProposal != nil }
        #expect(returned)
        #expect(model.oilProposal?.dueEpochDay == realToday)
    }

    @Test("createOilPlan inserts a PLANNED row with the proposed due window")
    func createOilPlanThroughTheSavePath() async throws {
        let (dependencies, model, root) = makeModel()
        defer {
            model.stop()
            try? FileManager.default.removeItem(at: root)
        }
        let vehicleId = try await seedVehicle(in: dependencies, name: "Daily")
        model.start()
        let selected = await waitUntil { model.selectedVehicleId == vehicleId }
        #expect(selected)

        let proposal = OilProposalCardModel(
            vehicleId: vehicleId,
            dueEpochDay: todayEpochDay + 10,
            dueKm: nil,
            windowKey: "\(todayEpochDay + 10)|",
            dueLine: .date(todayEpochDay + 10),
        )
        model.createOilPlan(from: proposal)
        let created = await waitUntil { model.cards.count == 1 }
        #expect(created)
        let row = model.cards[0].entity
        // The title reuses the card's catalog line.
        #expect(row.title == TimelineFormatters.localizedLabel("oil_plan_proposal_title"))
        #expect(row.status == .planned)
        let boxedDay = row.dueEpochDay
        #expect(boxedDay.map { $0.int64Value } == todayEpochDay + 10)
        let boxedKm = row.dueKm
        #expect(boxedKm == nil)
    }
}
