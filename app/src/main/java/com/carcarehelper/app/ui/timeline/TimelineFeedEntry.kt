package com.carcarehelper.app.ui.timeline

import java.time.LocalDate

/**
 * One LazyColumn entry of the timeline feed: a day block, or a year header
 * rendered at a year boundary between blocks (see [timelineFeedEntries]).
 * The `key`s back the list's item identity — `day-…` keeps the historical
 * day-block keying, the `year-…` namespace cannot collide with it.
 */
internal sealed interface TimelineFeedEntry {
    val key: String

    /** A scrolling year boundary, pinned by [stickyHeader] while shown. */
    data class YearHeader(
        val year: Int,
    ) : TimelineFeedEntry {
        override val key: String get() = "year-$year"
    }

    /** All feed rows of one day (one [DayBlock]). */
    data class Day(
        val epochDay: Long,
        val rows: List<TimelineRow>,
    ) : TimelineFeedEntry {
        override val key: String get() = "day-$epochDay"
    }
}

/**
 * PURE: day groups (newest first) → LazyColumn entries with a year header
 * before every block that opens a new year. The FIRST block always opens its
 * year ([previousYear] starts null), so the current year heads the feed —
 * also the single header a year-filtered feed shows.
 */
internal fun timelineFeedEntries(dayGroups: List<Pair<Long, List<TimelineRow>>>): List<TimelineFeedEntry> =
    buildList {
        var previousYear: Int? = null
        for ((epochDay, rows) in dayGroups) {
            val year = timelineEpochDayYear(epochDay)
            if (year != previousYear) {
                add(TimelineFeedEntry.YearHeader(year))
                previousYear = year
            }
            add(TimelineFeedEntry.Day(epochDay, rows))
        }
    }

/** The calendar year of an epoch day — zone-less ISO, same rule as [timelineRowYear]. */
internal fun timelineEpochDayYear(epochDay: Long): Int = LocalDate.ofEpochDay(epochDay).year
