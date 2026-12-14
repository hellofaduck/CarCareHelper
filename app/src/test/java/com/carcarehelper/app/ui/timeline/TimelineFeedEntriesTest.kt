package com.carcarehelper.app.ui.timeline

import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/**
 * PURE test of the timeline's year separators ([timelineFeedEntries]): a
 * header goes in exactly where the year changes between consecutive (newest
 * first) day blocks — including in front of the very first block, which is
 * also the ONLY header a year-filtered feed shows.
 */
class TimelineFeedEntriesTest {
    /** Epoch day of a calendar date (zone-less ISO, the Kotlin LocalDate rule). */
    private fun day(date: LocalDate): Long = date.toEpochDay()

    private fun rowsOf(vararg epochDays: Long): List<Pair<Long, List<TimelineRow>>> =
        epochDays.map { epochDay ->
            val row = TimelineRow.OdometerChange(OdometerEntryEntity(vehicleId = 1L, epochDay = epochDay, km = 1_000))
            epochDay to listOf(row)
        }

    @Test
    fun threeYears_headersExactlyAtYearBoundaries_andNowhereElse() {
        // Newest first, the feed's order: two 2025 blocks, two 2024, one 2023.
        val entries =
            timelineFeedEntries(
                rowsOf(
                    day(LocalDate.of(2025, 6, 1)),
                    day(LocalDate.of(2025, 1, 15)),
                    day(LocalDate.of(2024, 12, 31)),
                    day(LocalDate.of(2024, 1, 1)),
                    day(LocalDate.of(2023, 3, 10)),
                ),
            )

        val expected =
            listOf(
                TimelineFeedEntry.YearHeader(2025),
                TimelineFeedEntry.Day(day(LocalDate.of(2025, 6, 1)), emptyList()),
                TimelineFeedEntry.Day(day(LocalDate.of(2025, 1, 15)), emptyList()),
                TimelineFeedEntry.YearHeader(2024),
                TimelineFeedEntry.Day(day(LocalDate.of(2024, 12, 31)), emptyList()),
                TimelineFeedEntry.Day(day(LocalDate.of(2024, 1, 1)), emptyList()),
                TimelineFeedEntry.YearHeader(2023),
                TimelineFeedEntry.Day(day(LocalDate.of(2023, 3, 10)), emptyList()),
            )
        // Same kinds in the same order: headers only at positions 0, 3, 6.
        assertEquals(
            expected.map { it::class.simpleName },
            entries.map { it::class.simpleName },
        )
        // The exact years and day keys.
        assertEquals(
            listOf(2025, 2024, 2023),
            entries.filterIsInstance<TimelineFeedEntry.YearHeader>().map { it.year },
        )
        assertEquals(
            listOf("day-${day(LocalDate.of(2025, 6, 1))}", "day-${day(LocalDate.of(2025, 1, 15))}"),
            entries.filterIsInstance<TimelineFeedEntry.Day>().map { it.key }.take(2),
        )
        // Every Day entry carries its rows through untouched.
        assertEquals(1, (entries[1] as TimelineFeedEntry.Day).rows.size)
    }

    @Test
    fun sameYearConsecutiveBlocks_oneHeaderForTheWholeYear() {
        val entries =
            timelineFeedEntries(
                rowsOf(
                    day(LocalDate.of(2026, 12, 1)),
                    day(LocalDate.of(2026, 11, 2)),
                    day(LocalDate.of(2026, 1, 9)),
                ),
            )

        assertEquals(1, entries.filterIsInstance<TimelineFeedEntry.YearHeader>().size)
        assertEquals(TimelineFeedEntry.YearHeader(2026), entries.first())
    }

    @Test
    fun singleYearFeed_exactlyOneHeaderAtTop() {
        // The year-filtered feed: every row of one year, newest first.
        val entries =
            timelineFeedEntries(
                rowsOf(
                    day(LocalDate.of(2024, 8, 20)),
                    day(LocalDate.of(2024, 2, 3)),
                ),
            )

        assertEquals(3, entries.size)
        assertEquals(TimelineFeedEntry.YearHeader(2024), entries.first())
    }

    @Test
    fun emptyFeed_noHeaders() {
        assertEquals(emptyList<TimelineFeedEntry>(), timelineFeedEntries(emptyList()))
    }
}
