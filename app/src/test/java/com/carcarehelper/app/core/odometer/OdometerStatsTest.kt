package com.carcarehelper.app.core.odometer

import com.carcarehelper.app.core.toKdx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OdometerStatsTest {
    @Test
    fun averageKmPerDay_emptyList_isNull() {
        assertNull(OdometerStats.averageKmPerDay(emptyList()))
    }

    @Test
    fun averageKmPerDay_singlePoint_isNull() {
        assertNull(OdometerStats.averageKmPerDay(listOf(OdometerPoint(epochDay = 20_000, km = 100_000))))
    }

    @Test
    fun averageKmPerDay_sameDay_isNull() {
        val points =
            listOf(
                OdometerPoint(epochDay = 20_000, km = 100_000),
                OdometerPoint(epochDay = 20_000, km = 100_400),
            )
        assertNull(OdometerStats.averageKmPerDay(points))
    }

    @Test
    fun averageKmPerDay_twoPoints_spansWholeDistance() {
        val points =
            listOf(
                OdometerPoint(epochDay = 20_000, km = 100_000),
                OdometerPoint(epochDay = 20_010, km = 100_500),
            )
        assertEquals(50.0, OdometerStats.averageKmPerDay(points)!!, 1e-9)
    }

    @Test
    fun averageKmPerDay_unorderedPoints_sortedInternally() {
        val points =
            listOf(
                OdometerPoint(epochDay = 20_010, km = 100_500),
                OdometerPoint(epochDay = 20_000, km = 100_000),
            )
        assertEquals(50.0, OdometerStats.averageKmPerDay(points)!!, 1e-9)
    }

    @Test
    fun averageKmPerDay_intermediatePoints_doNotChangeDelta() {
        val points =
            listOf(
                OdometerPoint(epochDay = 20_000, km = 100_000),
                OdometerPoint(epochDay = 20_005, km = 100_700),
                OdometerPoint(epochDay = 20_010, km = 100_500),
            )
        // Delta is earliest→latest: 500 km over 10 days.
        assertEquals(50.0, OdometerStats.averageKmPerDay(points)!!, 1e-9)
    }

    @Test
    fun averageKmPerDay_zeroDelta_isZeroNotNull() {
        val points =
            listOf(
                OdometerPoint(epochDay = 20_000, km = 100_000),
                OdometerPoint(epochDay = 20_010, km = 100_000),
            )
        assertEquals(0.0, OdometerStats.averageKmPerDay(points)!!, 1e-9)
    }

    @Test
    fun projectTargetDate_evenPace_landsOnExactDay() {
        val points =
            listOf(
                OdometerPoint(epochDay = 20_000, km = 100_000),
                OdometerPoint(epochDay = 20_010, km = 100_500),
            )
        val today = LocalDate.of(2026, 6, 15)
        // Pace 50 km/day, 1_000 km remaining → 20 days.
        assertEquals(
            LocalDate.of(2026, 7, 5).toKdx(),
            OdometerStats.projectTargetDate(points, currentKm = 110_500, targetKm = 111_500, today = today.toKdx()),
        )
    }

    @Test
    fun projectTargetDate_fractionalPace_roundsUp() {
        val points =
            listOf(
                OdometerPoint(epochDay = 20_000, km = 100_000),
                OdometerPoint(epochDay = 20_003, km = 100_010),
            )
        val today = LocalDate.of(2026, 6, 15)
        // Pace 10/3 km/day, 10 km remaining → 3 days exactly... 10 / (10/3) = 3.
        assertEquals(
            LocalDate.of(2026, 6, 18).toKdx(),
            OdometerStats.projectTargetDate(points, currentKm = 100_020, targetKm = 100_030, today = today.toKdx()),
        )
        // 11 km remaining → 11 / (10/3) = 3.3 → ceil 4 days.
        assertEquals(
            LocalDate.of(2026, 6, 19).toKdx(),
            OdometerStats.projectTargetDate(points, currentKm = 100_020, targetKm = 100_031, today = today.toKdx()),
        )
    }

    @Test
    fun projectTargetDate_unknownPace_isNull() {
        assertNull(
            OdometerStats.projectTargetDate(
                points = listOf(OdometerPoint(epochDay = 20_000, km = 100_000)),
                currentKm = 100_000,
                targetKm = 101_000,
                today = LocalDate.of(2026, 6, 15).toKdx(),
            ),
        )
    }

    @Test
    fun projectTargetDate_zeroPace_isNull() {
        val points =
            listOf(
                OdometerPoint(epochDay = 20_000, km = 100_000),
                OdometerPoint(epochDay = 20_010, km = 100_000),
            )
        assertNull(
            OdometerStats.projectTargetDate(
                points = points,
                currentKm = 100_000,
                targetKm = 101_000,
                today = LocalDate.of(2026, 6, 15).toKdx(),
            ),
        )
    }

    @Test
    fun projectTargetDate_targetReached_isNull() {
        val points =
            listOf(
                OdometerPoint(epochDay = 20_000, km = 100_000),
                OdometerPoint(epochDay = 20_010, km = 100_500),
            )
        val today = LocalDate.of(2026, 6, 15)
        assertNull(
            OdometerStats.projectTargetDate(points, currentKm = 101_000, targetKm = 101_000, today = today.toKdx()),
        )
        assertNull(
            OdometerStats.projectTargetDate(points, currentKm = 101_500, targetKm = 101_000, today = today.toKdx()),
        )
    }

    @Test
    fun isValidNewEntry_emptyLog_acceptsAnything() {
        assertTrue(OdometerStats.isValidNewEntry(emptyList(), newKm = 0))
    }

    @Test
    fun isValidNewEntry_equalKm_isAllowed() {
        val points = listOf(OdometerPoint(epochDay = 20_000, km = 100_000))
        assertTrue(OdometerStats.isValidNewEntry(points, newKm = 100_000))
    }

    @Test
    fun isValidNewEntry_lowerThanLatest_isRejected() {
        val points = listOf(OdometerPoint(epochDay = 20_000, km = 100_000))
        assertFalse(OdometerStats.isValidNewEntry(points, newKm = 99_999))
    }

    @Test
    fun isValidNewEntry_higherThanLatest_isAccepted() {
        val points = listOf(OdometerPoint(epochDay = 20_000, km = 100_000))
        assertTrue(OdometerStats.isValidNewEntry(points, newKm = 100_001))
    }

    @Test
    fun isValidNewEntry_comparesAgainstMostRecentPoint() {
        val points =
            listOf(
                OdometerPoint(epochDay = 19_990, km = 99_000),
                OdometerPoint(epochDay = 20_000, km = 100_000),
            )
        // Higher than an older point but lower than the latest → rejected.
        assertFalse(OdometerStats.isValidNewEntry(points, newKm = 99_500))
        assertTrue(OdometerStats.isValidNewEntry(points, newKm = 100_000))
    }

    @Test
    fun isValidNewEntry_sameDayReadings_useMaxKm() {
        val points =
            listOf(
                OdometerPoint(epochDay = 20_000, km = 100_000),
                OdometerPoint(epochDay = 20_000, km = 100_300),
            )
        assertFalse(OdometerStats.isValidNewEntry(points, newKm = 100_100))
        assertTrue(OdometerStats.isValidNewEntry(points, newKm = 100_300))
    }

    @Test
    fun kmByYear_attributesEachIntervalToTheLaterReadingYear() {
        // Dec 30 2025 (20 459) -> Jan 3 2026 (20 463): the 400 km belong to 2026.
        val points =
            listOf(
                OdometerPoint(epochDay = 20_657, km = 100_000), // 2026-07-01, mid-2026 baseline pair below
                OdometerPoint(epochDay = 20_658, km = 100_400),
                OdometerPoint(epochDay = 20_459, km = 99_800), // 2025-12-30
                OdometerPoint(epochDay = 20_463, km = 100_000), // 2026-01-03
            )
        // Sorted: 20 459 (99 800) -> 20 463 (100 000) = +200 in 2026;
        //         20 657 (100 000) -> 20 658 (100 400) = +400 in 2026.
        assertEquals(listOf(2026 to 600), OdometerStats.kmByYear(points))
    }

    @Test
    fun kmByYear_splitsAtYearBoundary_andMergesSameYear() {
        val points =
            listOf(
                OdometerPoint(epochDay = 20_155, km = 50_000), // 2025-03-08 baseline
                OdometerPoint(epochDay = 20_449, km = 58_000), // 2025-12-27 -> 8 000 in 2025
                OdometerPoint(epochDay = 20_459, km = 60_500), // 2026-01-06 -> 2 500 in 2026
                OdometerPoint(epochDay = 20_800, km = 70_000), // 2026-12-13 -> 9 500 in 2026
            )
        assertEquals(listOf(2025 to 8_000, 2026 to 12_000), OdometerStats.kmByYear(points))
    }

    @Test
    fun kmByYear_negativeDeltaCountsAsZero_singlePointIsEmpty() {
        val wound =
            listOf(
                OdometerPoint(epochDay = 20_000, km = 100_000),
                OdometerPoint(epochDay = 20_010, km = 99_000), // corrected down -> 0
                OdometerPoint(epochDay = 20_020, km = 99_500), // +500 after the correction
            )
        assertEquals(listOf(2024 to 500), OdometerStats.kmByYear(wound))
        assertTrue(OdometerStats.kmByYear(listOf(OdometerPoint(20_000, 100_000))).isEmpty())
    }
}
