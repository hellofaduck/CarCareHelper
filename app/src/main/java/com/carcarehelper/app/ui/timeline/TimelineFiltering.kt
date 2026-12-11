package com.carcarehelper.app.ui.timeline

import java.time.LocalDate

/**
 * The "work type" filter dimension: the kinds of rows the feed is built from
 * — service records, standalone odometer readings and oil checks (which ride
 * on their reading as one combined row).
 */
internal enum class TimelineRowKind {
    OPERATION,
    ODOMETER_CHANGE,
    OIL_CHECK,
}

/**
 * What the two timeline filter dropdowns currently select. A null in either
 * dimension means «все» — that dimension does not restrict the feed.
 */
internal data class TimelineFilterSelection(
    val year: Int? = null,
    val kind: TimelineRowKind? = null,
) {
    companion object {
        /** Both dropdowns on «все». */
        val ALL = TimelineFilterSelection()
    }
}

/** The kind of feed row — the value the work-type dropdown filters by. */
internal fun timelineRowKind(row: TimelineRow): TimelineRowKind =
    when (row) {
        is TimelineRow.Operation -> TimelineRowKind.OPERATION
        is TimelineRow.OdometerChange -> TimelineRowKind.ODOMETER_CHANGE
        is TimelineRow.OilCheckChange -> TimelineRowKind.OIL_CHECK
    }

/** The calendar year the row's day falls in — the value the year dropdown filters by. */
internal fun timelineRowYear(row: TimelineRow): Int = LocalDate.ofEpochDay(row.epochDay).year

/**
 * PURE filter: rows + selected year + selected kind → filtered rows, order
 * preserved. Nulls mean «все» for that dimension.
 */
internal fun filterTimelineRows(
    rows: List<TimelineRow>,
    selection: TimelineFilterSelection,
): List<TimelineRow> =
    rows.filter { row ->
        (selection.year == null || timelineRowYear(row) == selection.year) &&
            (selection.kind == null || timelineRowKind(row) == selection.kind)
    }

/**
 * Distinct years present in the rows, newest first — the options of the year
 * dropdown (minus the leading «все» entry the UI adds itself).
 */
internal fun timelineFilterYears(rows: List<TimelineRow>): List<Int> =
    rows
        .map { row -> timelineRowYear(row) }
        .distinct()
        .sortedDescending()

/**
 * Distinct row kinds present in the rows, in stable enum declaration order —
 * the options of the work-type dropdown (minus the leading «все» entry).
 */
internal fun timelineFilterKinds(rows: List<TimelineRow>): List<TimelineRowKind> =
    TimelineRowKind.entries.filter { kind -> rows.any { row -> timelineRowKind(row) == kind } }

/**
 * Drops selections whose value the current rows no longer offer (e.g. the
 * filtered-for year belonged to a record that has since been deleted): that
 * dimension silently falls back to «все» instead of hiding everything.
 */
internal fun coerceTimelineFilter(
    selection: TimelineFilterSelection,
    years: Collection<Int>,
    kinds: Collection<TimelineRowKind>,
): TimelineFilterSelection =
    TimelineFilterSelection(
        year = selection.year?.takeIf { candidate -> candidate in years },
        kind = selection.kind?.takeIf { candidate -> candidate in kinds },
    )
