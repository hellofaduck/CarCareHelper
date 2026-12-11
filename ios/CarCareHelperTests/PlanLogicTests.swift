import Testing
@testable import CarCareHelper
import Shared

/// The pure plan assembly (PlanLogic): badge mapping mirroring Android's
/// WearBadge, the due-threshold semantics of the shared ReminderEngine,
/// due-line composition, the days-left presence rule, notes and the order
/// pass-through — no view model, no database.
struct PlanLogicTests {

    // MARK: - Fixtures

    /// Epoch day 20000 = 2024-10-04 (the date the timeline/parts tests pin).
    private let todayEpochDay: Int64 = 20_000

    private var today: Kotlinx_datetimeLocalDate {
        // The companion constructor from the regenerated header
        // (Shared.h LocalDateCompanion.fromEpochDays); the Int32 overload is
        // picked by the argument width.
        let day: Int32 = Int32(todayEpochDay)
        return Kotlinx_datetimeLocalDate.companion.fromEpochDays(epochDays: day)
    }

    private func plan(
        id: Int64,
        title: String = "Plan",
        dueEpochDay: Int64? = nil,
        dueKm: Int32? = nil,
        notes: String? = nil,
    ) -> PlannedMaintenanceEntity {
        PlannedMaintenanceEntity(
            id: id,
            vehicleId: 1,
            presetId: nil,
            title: title,
            dueEpochDay: dueEpochDay.map { KotlinLong(longLong: $0) },
            dueKm: dueKm.map { KotlinInt(int: $0) },
            status: .planned,
            notes: notes,
        )
    }

    private func status(
        dueEpochDay: Int64?,
        dueKm: Int32? = nil,
        currentOdometerKm: Int32? = nil,
    ) -> PartsThreshold? {
        PlanLogic.status(
            dueEpochDay: dueEpochDay,
            dueKm: dueKm,
            currentOdometerKm: currentOdometerKm,
            today: today,
        )
    }

    // MARK: - Badge mapping (Android WearBadge, PlanBadges.kt:46-78)

    @Test("OK and APPROACHING share the Soon chip, CRITICAL and OVERDUE the error ones")
    func badgeMappingMatchesWearBadge() {
        #expect(PlanBadge(PartsThreshold.ok) == .soon)
        #expect(PlanBadge(PartsThreshold.approaching) == .soon)
        #expect(PlanBadge(PartsThreshold.critical) == .critical)
        #expect(PlanBadge(PartsThreshold.overdue) == .overdue)
    }

    @Test("badge label keys and container severity follow the WearBadge triples")
    func badgeLabelsAndSeverity() {
        #expect(PlanBadge.soon.labelKey == "plan_wear_soon")
        #expect(PlanBadge.critical.labelKey == "plan_wear_critical")
        #expect(PlanBadge.overdue.labelKey == "plan_wear_overdue")
        #expect(!PlanBadge.soon.isError)
        #expect(PlanBadge.critical.isError)
        #expect(PlanBadge.overdue.isError)
    }

    // MARK: - Due thresholds (ReminderEngine.planDueThreshold via PlanBadges.kt:125-130)

    @Test("a plan with neither a due date nor a due km is quiet — nil threshold, nil badge")
    func noDueFieldsIsQuiet() {
        #expect(status(dueEpochDay: nil, dueKm: nil, currentOdometerKm: 50_000) == nil)
        let card = PlanLogic.cards(
            from: [plan(id: 1)],
            currentOdometerKm: 50_000,
            todayEpochDay: todayEpochDay,
        )[0]
        #expect(card.badge == nil)
        #expect(card.dueLine == PlanDueLine.none)
        #expect(card.daysLeft == nil)
    }

    @Test("a passed due date is overdue, the 14-day window is approaching, beyond it quiet")
    func dateThresholds() {
        #expect(status(dueEpochDay: todayEpochDay - 1) == .overdue)
        #expect(status(dueEpochDay: todayEpochDay) == .approaching)
        #expect(status(dueEpochDay: todayEpochDay + 14) == .approaching)
        #expect(status(dueEpochDay: todayEpochDay + 15) == nil)
    }

    @Test("reaching the due km is overdue even while the date is ahead")
    func odometerThreshold() {
        #expect(status(dueEpochDay: todayEpochDay + 60, dueKm: 60_000, currentOdometerKm: 60_000) == .overdue)
        #expect(status(dueEpochDay: todayEpochDay + 60, dueKm: 60_000, currentOdometerKm: 59_999) == nil)
    }

    @Test("a missing odometer defaults to 0 — a readingless car cannot reach a due km")
    func missingOdometerDefaultsToZero() {
        #expect(status(dueEpochDay: nil, dueKm: 1, currentOdometerKm: nil) == nil)
        #expect(status(dueEpochDay: nil, dueKm: 0, currentOdometerKm: nil) == .overdue)
    }

    // MARK: - Due-line composition (PlanListItems.kt:175-186)

    @Test("due lines take all four shapes: date only, km only, both, none")
    func dueLineShapes() {
        #expect(PlanLogic.dueLine(dueEpochDay: nil, dueKm: nil) == PlanDueLine.none)
        #expect(PlanLogic.dueLine(dueEpochDay: 20_000, dueKm: nil) == .date(20_000))
        #expect(PlanLogic.dueLine(dueEpochDay: nil, dueKm: 150_000) == .kilometers(150_000))
        #expect(PlanLogic.dueLine(dueEpochDay: 20_000, dueKm: 150_000) == .dateAndKilometers(20_000, 150_000))
    }

    // MARK: - Days-left presence rule (PlanBadges.kt:108-112 spirit)

    @Test("a dated non-overdue plan counts the days left, including day zero")
    func datedPlanCountsDays() {
        #expect(PlanLogic.daysLeft(dueEpochDay: 20_010, threshold: .approaching, todayEpochDay: todayEpochDay) == 10)
        #expect(PlanLogic.daysLeft(dueEpochDay: 20_000, threshold: .approaching, todayEpochDay: todayEpochDay) == 0)
        // A quiet (far-future) dated plan keeps its countdown on screen.
        #expect(PlanLogic.daysLeft(dueEpochDay: 20_100, threshold: nil, todayEpochDay: todayEpochDay) == 100)
    }

    @Test("an overdue plan hides the countdown — the chip already says it")
    func overdueSuppressesCountdown() {
        // Overdue by date…
        #expect(PlanLogic.daysLeft(dueEpochDay: 19_990, threshold: .overdue, todayEpochDay: todayEpochDay) == nil)
        // …and by odometer while the date is still ahead (a positive
        // countdown would contradict the chip).
        #expect(PlanLogic.daysLeft(dueEpochDay: 20_010, threshold: .overdue, todayEpochDay: todayEpochDay) == nil)
    }

    @Test("no date — no countdown, whatever the threshold")
    func noDateNoCountdown() {
        #expect(PlanLogic.daysLeft(dueEpochDay: nil, threshold: nil, todayEpochDay: todayEpochDay) == nil)
        #expect(PlanLogic.daysLeft(dueEpochDay: nil, threshold: .overdue, todayEpochDay: todayEpochDay) == nil)
    }

    // MARK: - Notes

    @Test("notes render when non-blank, trimmed; blank and nil are dropped")
    func notesPresence() {
        #expect(PlanLogic.displayNotes(nil) == nil)
        #expect(PlanLogic.displayNotes("") == nil)
        #expect(PlanLogic.displayNotes("   ") == nil)
        #expect(PlanLogic.displayNotes("  Use 5W-30  ") == "Use 5W-30")
    }

    // MARK: - Order pass-through (DAO id order, no re-sort)

    @Test("cards keep the repository order — Android renders the DAO rows unchanged")
    func cardsKeepRepositoryOrder() {
        // Fed in a shuffled (non-id) order on purpose: the assembler must not
        // reorder — PlanStateBuilder passes the open rows straight through
        // and PlanScreen renders them in DAO id order.
        let plans = [
            plan(id: 3, title: "Soon", dueEpochDay: todayEpochDay + 5),
            plan(id: 1, title: "Late", dueEpochDay: todayEpochDay - 3),
            plan(id: 2, title: "Undated"),
        ]
        let cards = PlanLogic.cards(from: plans, currentOdometerKm: nil, todayEpochDay: todayEpochDay)
        #expect(cards.map(\.entity.id) == [3, 1, 2])
        #expect(cards[0].badge == .soon)
        #expect(cards[1].badge == .overdue)
        #expect(cards[2].badge == nil)
        #expect(cards[0].dueLine == .date(todayEpochDay + 5))
        #expect(cards[2].dueLine == PlanDueLine.none)
    }
}
