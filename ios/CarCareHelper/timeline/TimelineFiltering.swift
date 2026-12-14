import Foundation

/// The "work type" filter dimension: the kinds of rows the feed is built
/// from. The `oilCheck` case mirrors Android's `TimelineRowKind.OIL_CHECK`
/// (ui/timeline/TimelineFiltering.kt) so the option order stays identical
/// when oil-check rows arrive; the iOS feed has no oil-check source yet, so
/// the case is simply never offered — `TimelineFiltering.filterKinds` lists
/// only the kinds the current rows actually carry.
enum TimelineRowKind: Hashable, CaseIterable {
    case operation
    case odometerChange
    case oilCheck

    /// The catalog key carrying the localized option label — the same keys
    /// the Android filter dropdown uses (TimelineFiltersUi.kt).
    var labelKey: String {
        switch self {
        case .operation: return "timeline_filter_kind_operation"
        case .odometerChange: return "timeline_filter_kind_odometer"
        case .oilCheck: return "timeline_filter_kind_oil_check"
        }
    }
}

/// What the two timeline filter pickers currently select. A nil in either
/// dimension means «все» — that dimension does not restrict the feed (the
/// Swift mirror of Android's `TimelineFilterSelection`; `all` is both
/// pickers on «все»).
struct TimelineFilterSelection: Hashable {
    var year: Int?
    var kind: TimelineRowKind?

    /// Both pickers on «все».
    static let all = TimelineFilterSelection()
}

/// Pure filtering logic of the timeline feed — the Swift mirror of Android's
/// ui/timeline/TimelineFiltering.kt. Filter AFTER the merge: the feed the
/// pickers cut is the already-merged row list (Android pipeline order:
/// merge → option lists → coerce → filter). File-level namespace (like
/// `TimelineMerge`/`PartsLogic`) so tests exercise it without the view
/// model; the views only bind.
enum TimelineFiltering {
    /// The calendar year the row's day falls in — the value the year picker
    /// filters by. Android uses `LocalDate.ofEpochDay(...)` — a zone-less ISO
    /// date — so the Gregorian year is recovered in UTC, NOT the device zone
    /// (a zone shift could roll a boundary day into the neighboring year).
    static func rowYear(of epochDay: Int64) -> Int {
        // GMT is a fixed known identifier — the unwrap cannot fail (the same
        // construction TimelineFormatters.date uses).
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(secondsFromGMT: 0)!
        let day = Date(timeIntervalSince1970: TimeInterval(epochDay) * 86_400)
        return utc.component(.year, from: day)
    }

    /// The kind of feed row — the value the work-type picker filters by.
    static func rowKind(of row: TimelineRow) -> TimelineRowKind {
        switch row {
        case .operation: return .operation
        case .odometer: return .odometerChange
        }
    }

    /// PURE filter: rows + selection → filtered rows, order preserved. A nil
    /// dimension means «все» — it does not restrict the feed; both nils (the
    /// `.all` selection) return every row.
    static func filterRows(
        _ rows: [TimelineRow],
        selection: TimelineFilterSelection,
    ) -> [TimelineRow] {
        rows.filter { row in
            (selection.year == nil || rowYear(of: row.epochDay) == selection.year)
                && (selection.kind == nil || rowKind(of: row) == selection.kind)
        }
    }

    /// Distinct years present in the rows, newest first — the year picker's
    /// options (minus the leading «все» item the UI adds itself).
    static func filterYears(in rows: [TimelineRow]) -> [Int] {
        let years = Set(rows.map { row in rowYear(of: row.epochDay) })
        return years.sorted(by: >)
    }

    /// The days of the given (already day-grouped, newest-first) feed that
    /// OPEN a new year — where a year divider renders above the day section.
    /// The first group always opens its year (there is nothing above it), so
    /// the current year heads the feed — and a year-filtered feed shows
    /// exactly the one divider at its top. The Swift mirror of Android's
    /// `timelineFeedEntries` year markers (ui/timeline/TimelineScreen.kt).
    static func yearOpeners(in dayGroups: [TimelineDayGroup]) -> Set<Int64> {
        var openers = Set<Int64>()
        var previousYear: Int?
        for group in dayGroups {
            let year = rowYear(of: group.epochDay)
            if year != previousYear {
                openers.insert(group.epochDay)
                previousYear = year
            }
        }
        return openers
    }

    /// Distinct row kinds present in the rows, in stable declaration order —
    /// the work-type picker's options (minus the leading «все» item).
    static func filterKinds(in rows: [TimelineRow]) -> [TimelineRowKind] {
        TimelineRowKind.allCases.filter { kind in
            rows.contains { row in rowKind(of: row) == kind }
        }
    }

    /// Drops picks whose value the current rows no longer offer (e.g. the
    /// filtered-for year belonged to a record that has since been deleted):
    /// that dimension silently falls back to «все» instead of hiding
    /// everything.
    static func coerce(
        _ selection: TimelineFilterSelection,
        years: [Int],
        kinds: [TimelineRowKind],
    ) -> TimelineFilterSelection {
        TimelineFilterSelection(
            year: selection.year.flatMap { year in years.contains(year) ? year : nil },
            kind: selection.kind.flatMap { kind in kinds.contains(kind) ? kind : nil },
        )
    }
}
