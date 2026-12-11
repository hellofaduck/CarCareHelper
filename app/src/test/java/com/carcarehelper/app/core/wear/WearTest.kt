package com.carcarehelper.app.core.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WearTest {
    @Test
    fun distanceFraction_halfway() {
        assertEquals(0.5f, Wear.distanceFraction(distanceDoneKm = 3_500, intervalKm = 7_000), 1e-6f)
    }

    @Test
    fun distanceFraction_overInterval_saturates() {
        assertEquals(1f, Wear.distanceFraction(distanceDoneKm = 9_944, intervalKm = 7_000), 1e-6f)
    }

    @Test
    fun distanceFraction_noDistance_isZero() {
        assertEquals(0f, Wear.distanceFraction(distanceDoneKm = 0, intervalKm = 7_000), 1e-6f)
        assertEquals(0f, Wear.distanceFraction(distanceDoneKm = -10, intervalKm = 7_000), 1e-6f)
    }

    @Test
    fun timeFraction_fullYear() {
        assertEquals(1f, Wear.timeFraction(daysElapsed = 365, intervalDays = 365), 1e-6f)
    }

    @Test
    fun overallFraction_timeWinsOverDistance() {
        val overall =
            Wear.overallFraction(
                distanceDoneKm = 1_000,
                intervalKm = 7_000,
                daysElapsed = 300,
                intervalDays = 365,
            )
        assertEquals(300f / 365f, overall, 1e-6f)
    }

    @Test
    fun invalidInterval_rejected() {
        assertThrows(IllegalArgumentException::class.java) {
            Wear.distanceFraction(distanceDoneKm = 1, intervalKm = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Wear.timeFraction(daysElapsed = 1, intervalDays = -5)
        }
    }

    @Test
    fun unsaturatedFractions_exceedOne() {
        assertEquals(
            9_944f / 7_000f,
            Wear.distanceFractionUnsaturated(distanceDoneKm = 9_944, intervalKm = 7_000),
            1e-6f,
        )
        assertEquals(
            400f / 365f,
            Wear.timeFractionUnsaturated(daysElapsed = 400, intervalDays = 365),
            1e-6f,
        )
    }

    @Test
    fun unsaturatedFractions_matchSaturatedBelowOne() {
        assertEquals(
            Wear.distanceFraction(distanceDoneKm = 3_500, intervalKm = 7_000),
            Wear.distanceFractionUnsaturated(distanceDoneKm = 3_500, intervalKm = 7_000),
            1e-6f,
        )
    }

    @Test
    fun unsaturatedFractions_invalidInterval_rejected() {
        assertThrows(IllegalArgumentException::class.java) {
            Wear.distanceFractionUnsaturated(distanceDoneKm = 1, intervalKm = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Wear.timeFractionUnsaturated(daysElapsed = 1, intervalDays = -5)
        }
    }

    @Test
    fun threshold_belowApproaching_isOk() {
        assertEquals(
            WearThreshold.OK,
            Wear.threshold(distanceDoneKm = 5_599, intervalKm = 7_000, daysElapsed = 0, intervalDays = 365),
        )
    }

    @Test
    fun threshold_exactlyEightyPercent_isApproaching() {
        assertEquals(
            WearThreshold.APPROACHING,
            Wear.threshold(distanceDoneKm = 5_600, intervalKm = 7_000, daysElapsed = 0, intervalDays = 365),
        )
    }

    @Test
    fun threshold_justBelowNinetyFivePercent_isApproaching() {
        assertEquals(
            WearThreshold.APPROACHING,
            Wear.threshold(distanceDoneKm = 6_649, intervalKm = 7_000, daysElapsed = 0, intervalDays = 365),
        )
    }

    @Test
    fun threshold_exactlyNinetyFivePercent_isCritical() {
        assertEquals(
            WearThreshold.CRITICAL,
            Wear.threshold(distanceDoneKm = 6_650, intervalKm = 7_000, daysElapsed = 0, intervalDays = 365),
        )
    }

    @Test
    fun threshold_exactlyAtInterval_isCriticalNotOverdue() {
        // Saturated fraction is 1.0 — OVERDUE requires strictly more than one interval.
        assertEquals(
            WearThreshold.CRITICAL,
            Wear.threshold(distanceDoneKm = 7_000, intervalKm = 7_000, daysElapsed = 365, intervalDays = 365),
        )
    }

    @Test
    fun threshold_overdueByKmOnly() {
        assertEquals(
            WearThreshold.OVERDUE,
            Wear.threshold(distanceDoneKm = 7_001, intervalKm = 7_000, daysElapsed = 10, intervalDays = 365),
        )
    }

    @Test
    fun threshold_overdueByTimeOnly() {
        assertEquals(
            WearThreshold.OVERDUE,
            Wear.threshold(distanceDoneKm = 1_000, intervalKm = 7_000, daysElapsed = 366, intervalDays = 365),
        )
    }

    @Test
    fun threshold_timeDimensionWinsWhileUnderInterval() {
        // Distance fraction 0.5, time fraction ~0.82 → APPROACHING via time.
        assertEquals(
            WearThreshold.APPROACHING,
            Wear.threshold(distanceDoneKm = 3_500, intervalKm = 7_000, daysElapsed = 300, intervalDays = 365),
        )
    }
}
