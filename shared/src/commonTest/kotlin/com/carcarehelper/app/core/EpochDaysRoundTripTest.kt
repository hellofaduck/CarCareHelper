package com.carcarehelper.app.core

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Smoke tests for the kotlinx-datetime epoch-day API the whole core/ relies on
 * (phase-1 java.time replacement). `toEpochDays(): Long` /
 * `LocalDate.fromEpochDays(Int)` is the storage format for every date column
 * and CSV cell, so a commonTest pins the round-trip on all targets, including
 * the freshly registered iOS ones (docs/ios-port.md phase 2).
 */
class EpochDaysRoundTripTest {
    @Test
    fun epochDaysRoundTripPreservesDate() {
        val dates =
            listOf(
                LocalDate(1970, 1, 1), // epoch day 0
                LocalDate(2000, 2, 29), // leap day
                LocalDate(2026, 12, 7),
            )
        dates.forEach { date ->
            assertEquals(date, LocalDate.fromEpochDays(date.toEpochDays().toInt()))
        }
    }

    @Test
    fun knownDatesMapToExpectedEpochDays() {
        assertEquals(0L, LocalDate(1970, 1, 1).toEpochDays())
        // 2020-01-01 is 18262 (50y incl. 12 leap years); 2026 is +6y and
        // Dec 7 is day-of-year 341 of a non-leap year.
        assertEquals(20794L, LocalDate(2026, 12, 7).toEpochDays())
        assertEquals(LocalDate(2026, 12, 7), LocalDate.fromEpochDays(20794))
    }
}
