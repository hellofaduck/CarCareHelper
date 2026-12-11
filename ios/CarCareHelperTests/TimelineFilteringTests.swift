import Testing
@testable import CarCareHelper
import Shared

/// The pure feed filtering of the timeline (TimelineFiltering) — the Swift
/// mirror of Android's TimelineFiltering behavior, fed with hand-built rows.
/// No view model, no storage involved.
struct TimelineFilteringTests {

    // MARK: - Fixtures

    /// Epoch days chosen from the UTC Gregorian calendar (the zone the year
    /// is computed in): 19358 = 2023-01-01, 19889 = 2024-06-15,
    /// 20000 = 2024-10-04. Rows are built through the exported Kotlin
    /// entity initializers, like TimelineMergeTests does (OperationRow has
    /// only `init(entity:)` — defining it suppresses the memberwise init).
    private func operation(id: Int64, epochDay: Int64) -> TimelineRow {
        .operation(TimelineRow.OperationRow(entity: OperationEntity(
            id: id,
            vehicleId: 1,
            epochDay: epochDay,
            odometerKm: nil,
            category: .maintenance,
            title: "Замена масла",
            details: nil,
            partsCost: nil,
            laborCost: nil,
            totalCost: nil,
            place: nil,
            comment: nil,
            isMaintenance: false,
        )))
    }

    private func odometer(id: Int64, epochDay: Int64, km: Int32 = 42_000) -> TimelineRow {
        .odometer(TimelineRow.OdometerRow(id: id, epochDay: epochDay, km: km))
    }

    /// A mixed feed in feed order (newest day first), like the merge leaves it.
    private var mixedFeed: [TimelineRow] {
        [
            operation(id: 1, epochDay: 20_000), // 2024
            odometer(id: 2, epochDay: 20_000, km: 50_000), // 2024
            odometer(id: 3, epochDay: 19_889, km: 49_000), // 2024
            operation(id: 4, epochDay: 19_358), // 2023
        ]
    }

    // MARK: - The year dimension

    /// Parameterized year cases: zone-less ISO arithmetic, so day -1 is still
    /// 1969 and the 1970→1971 boundary flips exactly at day 365.
    @Test(arguments: [
        (-1 as Int64, 1969),
        (0 as Int64, 1970),
        (364 as Int64, 1970),
        (365 as Int64, 1971),
        (19_358 as Int64, 2023),
        (19_889 as Int64, 2024),
        (20_000 as Int64, 2024),
    ])
    func rowYearBoundaryCases(epochDay: Int64, expectedYear: Int) {
        #expect(TimelineFiltering.rowYear(of: epochDay) == expectedYear)
    }

    @Test("filterYears lists distinct years newest first")
    func filterYearsAreDistinctAndDescending() {
        let years = TimelineFiltering.filterYears(in: mixedFeed)
        #expect(years == [2024, 2023])
    }

    @Test("filterYears of an empty feed is empty")
    func filterYearsEmptyFeed() {
        #expect(TimelineFiltering.filterYears(in: []).isEmpty)
    }

    // MARK: - The work-type dimension

    @Test("rowKind maps feed rows to their filter kind")
    func rowKindMapping() {
        #expect(TimelineFiltering.rowKind(of: operation(id: 1, epochDay: 0)) == .operation)
        #expect(TimelineFiltering.rowKind(of: odometer(id: 2, epochDay: 0)) == .odometerChange)
    }

    @Test("filterKinds lists only present kinds in stable declaration order")
    func filterKindsAreDeclarationOrderedAndPresentOnly() {
        // Reversed feed (odometer rows first) must NOT reorder the options.
        let kinds = TimelineFiltering.filterKinds(in: mixedFeed.reversed())
        #expect(kinds == [.operation, .odometerChange])
        #expect(!kinds.contains(.oilCheck)) // no oil-check source on iOS yet
    }

    @Test("filterKinds of an empty feed is empty")
    func filterKindsEmptyFeed() {
        #expect(TimelineFiltering.filterKinds(in: []).isEmpty)
    }

    @Test("filter option labels use the shared catalog keys")
    func kindLabelKeys() {
        #expect(TimelineRowKind.operation.labelKey == "timeline_filter_kind_operation")
        #expect(TimelineRowKind.odometerChange.labelKey == "timeline_filter_kind_odometer")
        #expect(TimelineRowKind.oilCheck.labelKey == "timeline_filter_kind_oil_check")
    }

    // MARK: - filterRows (the pick cuts the merged feed)

    @Test("the ALL selection keeps every row in feed order")
    func allSelectionKeepsEverything() {
        let rows = TimelineFiltering.filterRows(mixedFeed, selection: .all)
        #expect(rows == mixedFeed)
        #expect(rows.map(\.id) == mixedFeed.map(\.id))
    }

    @Test("a year pick cuts rows of other years, order preserved")
    func yearPickFiltersByRowYear() {
        let rows = TimelineFiltering.filterRows(
            mixedFeed,
            selection: TimelineFilterSelection(year: 2024, kind: nil),
        )
        #expect(rows.map(\.id) == ["op-1", "odo-2", "odo-3"])
    }

    @Test("a kind pick cuts rows of other kinds, order preserved")
    func kindPickFiltersByRowKind() {
        let operations = TimelineFiltering.filterRows(
            mixedFeed,
            selection: TimelineFilterSelection(year: nil, kind: .operation),
        )
        #expect(operations.map(\.id) == ["op-1", "op-4"])
        let odometers = TimelineFiltering.filterRows(
            mixedFeed,
            selection: TimelineFilterSelection(year: nil, kind: .odometerChange),
        )
        #expect(odometers.map(\.id) == ["odo-2", "odo-3"])
    }

    @Test("both dimensions AND together")
    func bothDimensionsFilterTogether() {
        let rows = TimelineFiltering.filterRows(
            mixedFeed,
            selection: TimelineFilterSelection(year: 2023, kind: .operation),
        )
        #expect(rows.map(\.id) == ["op-4"])
        // Same pick against the other year matches nothing.
        let empty = TimelineFiltering.filterRows(
            mixedFeed,
            selection: TimelineFilterSelection(year: 2024, kind: .operation),
        )
        #expect(empty.map(\.id) == ["op-1"])
    }

    @Test("filtering an empty feed stays empty for any selection")
    func filterEmptyFeed() {
        let rows = TimelineFiltering.filterRows(
            [],
            selection: TimelineFilterSelection(year: 2024, kind: .operation),
        )
        #expect(rows.isEmpty)
    }

    // MARK: - Coercion (a stale pick silently falls back to «все»)

    @Test(
        "coerce keeps offered picks and drops stale ones per dimension",
        arguments: [
            // (picked year, picked kind) → (coerced year, coerced kind)
            (2024 as Int?, TimelineRowKind?.some(.operation), 2024 as Int?, TimelineRowKind?.some(.operation)),
            (2023 as Int?, TimelineRowKind?.some(.odometerChange), 2023 as Int?, TimelineRowKind?.some(.odometerChange)),
            (1999 as Int?, TimelineRowKind?.some(.operation), nil as Int?, TimelineRowKind?.some(.operation)),
            (2024 as Int?, TimelineRowKind?.some(.oilCheck), 2024 as Int?, nil as TimelineRowKind?),
            (1999 as Int?, TimelineRowKind?.some(.oilCheck), nil as Int?, nil as TimelineRowKind?),
            (nil as Int?, nil as TimelineRowKind?, nil as Int?, nil as TimelineRowKind?),
        ],
    )
    func coercePerDimension(
        pickedYear: Int?,
        pickedKind: TimelineRowKind?,
        coercedYear: Int?,
        coercedKind: TimelineRowKind?,
    ) {
        let years = TimelineFiltering.filterYears(in: mixedFeed) // [2024, 2023]
        let kinds = TimelineFiltering.filterKinds(in: mixedFeed) // [.operation, .odometerChange]
        let coerced = TimelineFiltering.coerce(
            TimelineFilterSelection(year: pickedYear, kind: pickedKind),
            years: years,
            kinds: kinds,
        )
        #expect(coerced.year == coercedYear)
        #expect(coerced.kind == coercedKind)
    }

    @Test("coerce is idempotent for an already-coerced selection")
    func coerceIsIdempotent() {
        let years = TimelineFiltering.filterYears(in: mixedFeed)
        let kinds = TimelineFiltering.filterKinds(in: mixedFeed)
        let picked = TimelineFilterSelection(year: 2024, kind: .operation)
        let once = TimelineFiltering.coerce(picked, years: years, kinds: kinds)
        let twice = TimelineFiltering.coerce(once, years: years, kinds: kinds)
        #expect(once == twice)
    }

    // MARK: - Pipeline order (filter AFTER the merge)

    @Test("filtering the merged feed cuts standalone readings without touching operations")
    func filterAfterMerge() throws {
        // The same merge TimelineMergeTests covers, then the work-type pick —
        // the model's rebuild pipeline is merge → filter, never the reverse.
        let merged = TimelineMerge.rows(
            operations: [
                OperationEntity(
                    id: 1,
                    vehicleId: 1,
                    epochDay: 20_000,
                    odometerKm: KotlinInt(int: 42_000),
                    category: .maintenance,
                    title: "ТО",
                    details: nil,
                    partsCost: nil,
                    laborCost: nil,
                    totalCost: KotlinLong(longLong: 9_000),
                    place: nil,
                    comment: nil,
                    isMaintenance: true,
                ),
            ],
            odometerEntries: [
                OdometerEntryEntity(id: 7, vehicleId: 1, epochDay: 20_000, km: 42_000, note: nil), // deduped
                OdometerEntryEntity(id: 8, vehicleId: 1, epochDay: 19_358, km: 41_000, note: nil),
            ],
        )
        // The (day, km) pair dropped entry 7, so the merged feed is op-1 + odo-8.
        #expect(merged.map(\.id) == ["op-1", "odo-8"])
        // The 2023 year pick cuts the whole 2024 day block.
        let year2023 = TimelineFiltering.filterRows(
            merged,
            selection: TimelineFilterSelection(year: 2023, kind: nil),
        )
        #expect(year2023.map(\.id) == ["odo-8"])
    }
}
