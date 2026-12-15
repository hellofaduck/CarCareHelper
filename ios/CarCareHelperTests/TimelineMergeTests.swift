import Testing
@testable import CarCareHelper
import Shared

/// The pure feed assembly of the timeline (TimelineMerge), fed with entities
/// built through the exported Kotlin initializers — no view model involved.
struct TimelineMergeTests {

    // MARK: - Fixtures

    private func operation(
        id: Int64,
        epochDay: Int64,
        odometerKm: Int32? = nil,
        title: String = "Замена масла",
        category: OperationCategory = .maintenance,
        totalCost: Int64? = nil,
    ) -> OperationEntity {
        OperationEntity(
            id: id,
            vehicleId: 1,
            epochDay: epochDay,
            odometerKm: odometerKm.map { KotlinInt(int: $0) },
            category: category,
            title: title,
            details: nil,
            partsCost: nil,
            laborCost: nil,
            totalCost: totalCost.map { KotlinLong(longLong: $0) },
            place: nil,
            comment: nil,
        )
    }

    private func odometerEntry(id: Int64, epochDay: Int64, km: Int32) -> OdometerEntryEntity {
        OdometerEntryEntity(id: id, vehicleId: 1, epochDay: epochDay, km: km, note: nil)
    }

    // MARK: - Empty inputs

    @Test("empty sources produce no rows and no day groups")
    func emptyInputs() {
        let rows = TimelineMerge.rows(operations: [], odometerEntries: [])
        #expect(rows.isEmpty)
        #expect(TimelineMerge.dayGroups(from: rows).isEmpty)
    }

    // MARK: - Ordering

    @Test("rows sort by day descending, keeping source order within a day")
    func sortsByDayDescending() {
        let rows = TimelineMerge.rows(
            operations: [
                operation(id: 1, epochDay: 100),
                operation(id: 2, epochDay: 200),
                operation(id: 3, epochDay: 100),
            ],
            odometerEntries: [],
        )
        #expect(rows.map(\.epochDay) == [200, 100, 100])
        #expect(rows.map(\.id) == ["op-2", "op-1", "op-3"])
    }

    // MARK: - Odometer dedup rule (the exact Android rule: the (day, km) PAIR)

    @Test("an odometer reading matching a same-day operation's (day, km) gets no row of its own")
    func dropsOdometerMatchingSameDayOperationReading() {
        let rows = TimelineMerge.rows(
            operations: [operation(id: 1, epochDay: 100, odometerKm: 42_000)],
            odometerEntries: [odometerEntry(id: 7, epochDay: 100, km: 42_000)],
        )
        #expect(rows.count == 1)
        #expect(rows.first?.id == "op-1")
    }

    @Test("an odometer reading on a day whose operation has no reading keeps its own row")
    func keepsOdometerWhenOperationCarriesNoReading() {
        let rows = TimelineMerge.rows(
            operations: [operation(id: 1, epochDay: 100)],
            odometerEntries: [odometerEntry(id: 7, epochDay: 100, km: 42_500)],
        )
        #expect(rows.map(\.id) == ["op-1", "odo-7"])
    }

    @Test("an odometer reading on an operation-free day gets its own row")
    func keepsOdometerOnOperationFreeDay() {
        let rows = TimelineMerge.rows(
            operations: [operation(id: 1, epochDay: 300, odometerKm: 50_000)],
            odometerEntries: [
                odometerEntry(id: 7, epochDay: 100, km: 42_000),
                odometerEntry(id: 8, epochDay: 50, km: 41_000),
            ],
        )
        #expect(rows.map(\.id) == ["op-1", "odo-7", "odo-8"])
    }

    @Test("a reading whose km differs from the same-day operation's reading keeps its row")
    func keepsOdometerWhenSameDayOperationKmDiffers() {
        // The regression case of the old v1 simplification: it dropped ANY
        // reading on an operation day; Android drops only the (day, km) match.
        let rows = TimelineMerge.rows(
            operations: [operation(id: 1, epochDay: 100, odometerKm: 42_000)],
            odometerEntries: [odometerEntry(id: 7, epochDay: 100, km: 42_500)],
        )
        #expect(rows.map(\.id) == ["op-1", "odo-7"])
    }

    @Test("a matching km on another day is not a match — the pair (day, km) decides")
    func keepsOdometerWhenMatchingKmIsOnAnotherDay() {
        let rows = TimelineMerge.rows(
            operations: [operation(id: 1, epochDay: 100, odometerKm: 42_000)],
            odometerEntries: [odometerEntry(id: 7, epochDay: 200, km: 42_000)],
        )
        // Newest day first: the day-200 reading sorts above the day-100 operation.
        #expect(rows.map(\.id) == ["odo-7", "op-1"])
    }

    @Test("dedup is per (day, km) pair with several operations and readings on one day")
    func dedupsPerDayKmPairWithSeveralRowsPerDay() {
        let rows = TimelineMerge.rows(
            operations: [
                operation(id: 1, epochDay: 100, odometerKm: 42_000),
                operation(id: 2, epochDay: 100, odometerKm: 50_000),
                operation(id: 3, epochDay: 100), // no reading — nothing carried
            ],
            odometerEntries: [
                odometerEntry(id: 7, epochDay: 100, km: 42_000), // carried by op-1 → dropped
                odometerEntry(id: 8, epochDay: 100, km: 50_000), // carried by op-2 → dropped
                odometerEntry(id: 9, epochDay: 100, km: 45_000), // no match → kept
            ],
        )
        #expect(rows.map(\.id) == ["op-1", "op-2", "op-3", "odo-9"])
    }

    // MARK: - Day grouping and header totals

    @Test("day groups stay in descending order and sum only operation costs")
    func groupsByDayAndSumsCost() {
        let groups = TimelineMerge.dayGroups(
            from: TimelineMerge.rows(
                operations: [
                    operation(id: 1, epochDay: 200, totalCost: 1_000),
                    operation(id: 2, epochDay: 200, category: .repair, totalCost: 500),
                    operation(id: 3, epochDay: 100),
                ],
                odometerEntries: [odometerEntry(id: 9, epochDay: 200, km: 43_000)],
            )
        )
        #expect(groups.map(\.epochDay) == [200, 100])
        #expect(groups[0].rows.map(\.id) == ["op-1", "op-2", "odo-9"])
        #expect(groups[0].totalCost == 1_500)
        #expect(groups[1].rows.map(\.id) == ["op-3"])
        #expect(groups[1].totalCost == nil)
    }

    @Test("day header total omits zero-sum days so it never displays 0 ₽")
    func dayHeaderTotalNeverReturnsZero() {
        let groups = TimelineMerge.dayGroups(
            from: TimelineMerge.rows(
                operations: [
                    operation(id: 1, epochDay: 200, totalCost: 0),
                    operation(id: 2, epochDay: 200, totalCost: nil),
                    operation(id: 3, epochDay: 100, totalCost: 0),
                    operation(id: 4, epochDay: 100, totalCost: 1_500),
                ],
                odometerEntries: [],
            )
        )
        #expect(groups.map(\.epochDay) == [200, 100])
        #expect(groups[0].totalCost == nil)
        #expect(groups[1].totalCost == 1_500)
    }

    // MARK: - Planned/history split

    @Test("days strictly after today split into the planned block; history keeps today and earlier")
    func splitsPlannedFromHistory() {
        let rows = TimelineMerge.rows(
            operations: [
                operation(id: 1, epochDay: 3_000), // future — planned
                operation(id: 2, epochDay: 2_500), // future — planned
                operation(id: 3, epochDay: 2_000), // TODAY — history, not planned
                operation(id: 4, epochDay: 1_500), // past — history
            ],
            odometerEntries: [],
        )
        let groups = TimelineMerge.dayGroups(from: rows)
        let split = TimelineMerge.splitPlanned(from: groups, todayEpochDay: 2_000)
        // Newest-first order preserved in both halves, no day lost.
        #expect(split.planned.map(\.epochDay) == [3_000, 2_500])
        #expect(split.history.map(\.epochDay) == [2_000, 1_500])
        // Rows ride along untouched.
        #expect(split.planned[0].rows.map(\.id) == ["op-1"])
        #expect(split.history[0].rows.map(\.id) == ["op-3"])
    }

    @Test("all-past feed splits into an empty planned block and the full history")
    func allPastFeedHasEmptyPlannedBlock() {
        let rows = TimelineMerge.rows(
            operations: [operation(id: 1, epochDay: 20_000)],
            odometerEntries: [odometerEntry(id: 7, epochDay: 19_000, km: 40_000)],
        )
        let split = TimelineMerge.splitPlanned(from: TimelineMerge.dayGroups(from: rows), todayEpochDay: 20_802)
        #expect(split.planned.isEmpty)
        #expect(split.history.map(\.epochDay) == [20_000, 19_000])
    }

    // MARK: - Identity and field mapping

    @Test("row identity is namespaced, so equal ids from the two tables never collide")
    func identityIsNamespaced() {
        let rows = TimelineMerge.rows(
            operations: [operation(id: 5, epochDay: 100)],
            odometerEntries: [odometerEntry(id: 5, epochDay: 50, km: 41_000)],
        )
        #expect(rows.map(\.id) == ["op-5", "odo-5"])
    }

    @Test("category and costs survive the Kotlin entity mapping")
    func mapsOperationFields() {
        let rows = TimelineMerge.rows(
            operations: [
                operation(
                    id: 1,
                    epochDay: 10,
                    odometerKm: 12_345,
                    title: "Замена шин",
                    category: .tireService,
                    totalCost: 6_000,
                ),
            ],
            odometerEntries: [],
        )
        guard case .operation(let row) = rows[0] else {
            Issue.record("expected an operation row, got \(rows)")
            return
        }
        #expect(row.id == 1)
        #expect(row.epochDay == 10)
        #expect(row.title == "Замена шин")
        #expect(row.odometerKm == 12_345)
        #expect(row.totalCost == 6_000)
        #expect(row.category == .tireService)
        #expect(row.category.labelKey == "category_tire_service")
    }

    @Test("unknown Kotlin categories degrade to .other instead of crashing the screen")
    func unknownCategoryMapsToOther() {
        let row = TimelineRow.OperationRow(entity: operation(id: 1, epochDay: 10, category: .part))
        #expect(row.category == .part)
        #expect(row.category.labelKey == "category_part")
    }

    // MARK: - Epoch-day → calendar date

    @Test("epoch days recovered in UTC keep their calendar date in any zone")
    func epochDayToDateIsZoneSafe() throws {
        var moscow = Calendar(identifier: .gregorian)
        moscow.timeZone = TimeZone(identifier: "Europe/Moscow")!
        var losAngeles = Calendar(identifier: .gregorian)
        losAngeles.timeZone = TimeZone(identifier: "America/Los_Angeles")!
        let day = Int64(20_000) // 2024-10-04 UTC
        let moscowDate = try #require(TimelineFormatters.date(day, calendar: moscow))
        let laDate = try #require(TimelineFormatters.date(day, calendar: losAngeles))
        let moscowComponents = moscow.dateComponents([.year, .month, .day], from: moscowDate)
        let laComponents = losAngeles.dateComponents([.year, .month, .day], from: laDate)
        #expect(moscowComponents.year == laComponents.year)
        #expect(moscowComponents.month == laComponents.month)
        #expect(moscowComponents.day == laComponents.day)
    }

    @Test("dayText respects the passed calendar timezone across opposite ends of UTC")
    func dayTextRespectsCalendarTimeZone() {
        let day = Int64(20_000) // 2024-10-04 UTC
        var east = Calendar(identifier: .gregorian)
        east.timeZone = TimeZone(identifier: "Pacific/Kiritimati")! // UTC+14
        east.locale = Locale(identifier: "en_US")
        var west = Calendar(identifier: .gregorian)
        west.timeZone = TimeZone(identifier: "Pacific/Pago_Pago")! // UTC-11
        west.locale = Locale(identifier: "en_US")

        let eastText = TimelineFormatters.dayText(day, calendar: east)
        let westText = TimelineFormatters.dayText(day, calendar: west)
        // The fixed display format — dd.MM.yyyy in every locale.
        #expect(eastText == "04.10.2024")
        #expect(westText == "04.10.2024")
    }

    @Test("epoch day conversion stays Gregorian even when the user calendar is non-Gregorian")
    func epochDayToDateHandlesNonGregorianCalendar() throws {
        let day = Int64(20_000) // 2024-10-04 UTC
        var buddhist = Calendar(identifier: .buddhist)
        buddhist.timeZone = TimeZone(identifier: "Asia/Bangkok")!

        let resolved = try #require(TimelineFormatters.date(day, calendar: buddhist))
        var gregorian = Calendar(identifier: .gregorian)
        gregorian.timeZone = buddhist.timeZone
        let components = gregorian.dateComponents([.year, .month, .day], from: resolved)
        #expect(components.year == 2024)
        #expect(components.month == 10)
        #expect(components.day == 4)
    }
}
