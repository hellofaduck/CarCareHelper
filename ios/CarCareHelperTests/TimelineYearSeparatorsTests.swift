import Testing
@testable import CarCareHelper
import Shared

/// The timeline's year separators (TimelineFiltering.yearOpeners): a divider
/// goes in exactly where the year changes between consecutive (newest first)
/// day groups — including above the very first group, which is also the ONLY
/// divider a year-filtered feed shows. Pure logic, no view model.
struct TimelineYearSeparatorsTests {

    // MARK: - Fixtures

    /// Epoch day of a calendar date (UTC, the Kotlin `toEpochDays` rule).
    private func day(_ year: Int, _ month: Int, _ dayOfMonth: Int) -> Int64 {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 0)!
        var components = DateComponents()
        components.year = year
        components.month = month
        components.day = dayOfMonth
        return Int64(calendar.date(from: components)!.timeIntervalSince1970 / 86_400)
    }

    /// One day group with a single (empty-cost) operation row.
    private func group(_ epochDay: Int64) -> TimelineDayGroup {
        let entity = OperationEntity(
            id: epochDay,
            vehicleId: 1,
            epochDay: epochDay,
            odometerKm: nil,
            category: .other,
            title: "Day",
            details: nil,
            partsCost: nil,
            laborCost: nil,
            totalCost: nil,
            place: nil,
            comment: nil,
        )
        return TimelineDayGroup(epochDay: epochDay, rows: [.operation(TimelineRow.OperationRow(entity: entity))])
    }

    /// Newest-first day groups for the given days (the feed's order).
    private func feed(_ days: [Int64]) -> [TimelineDayGroup] {
        days.sorted(by: >).map(group)
    }

    // MARK: - Boundary placement

    @Test("three years: dividers exactly at the year boundaries and nowhere else")
    func dividersAtYearBoundaries() {
        let groups = feed([
            day(2025, 6, 1),
            day(2025, 1, 15),
            day(2024, 12, 31),
            day(2024, 1, 1),
            day(2023, 3, 10),
        ])
        let openers = TimelineFiltering.yearOpeners(in: groups)
        #expect(openers == [
            day(2025, 6, 1),
            day(2024, 12, 31),
            day(2023, 3, 10),
        ])
        // And no divider inside a year: the second block of 2025/2024 is not an opener.
        #expect(!openers.contains(day(2025, 1, 15)))
        #expect(!openers.contains(day(2024, 1, 1)))
    }

    @Test("consecutive blocks of one year get a single divider at the year's first block")
    func oneDividerPerYear() {
        let groups = feed([day(2026, 12, 1), day(2026, 11, 2), day(2026, 1, 9)])
        let openers = TimelineFiltering.yearOpeners(in: groups)
        #expect(openers.count == 1)
        #expect(openers == [day(2026, 12, 1)])
    }

    @Test("the divider year matches the block's UTC calendar year")
    func dividerYearMatchesRowYear() throws {
        let groups = feed([day(2024, 2, 29)])
        let opener = try #require(TimelineFiltering.yearOpeners(in: groups).first)
        #expect(TimelineFiltering.rowYear(of: opener) == 2024)
    }

    @Test("a year-filtered feed (one year only) shows exactly one divider at the top")
    func yearFilteredFeedHasExactlyOneDivider() {
        // The filtered feed: TimelineFiltering.filterRows with the 2024 pick,
        // then regrouped — exactly what rebuildDerivedState does.
        let groups = feed([day(2024, 8, 20), day(2024, 2, 3)])
        let openers = TimelineFiltering.yearOpeners(in: groups)
        #expect(openers.count == 1)
        // The single divider sits at the TOP group.
        #expect(groups.first.map { openers.contains($0.epochDay) } == true)
    }

    @Test("an empty feed has no dividers")
    func emptyFeedHasNoDividers() {
        #expect(TimelineFiltering.yearOpeners(in: []).isEmpty)
    }
}
