package com.carcarehelper.app.ui.profile

import com.carcarehelper.app.data.db.entity.OilCheckEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * The pure row builder behind the oil history: per-interval consumption
 * rate in ml per 1000 km and its wiring to the PREVIOUS interval for the
 * dynamics comparison.
 */
class OilCheckRowsTest {
    @Test
    fun rate_rounds_and_needsADropWithRealDistance() {
        // −15% over 3,100 km → 150 ml / 3,100 km × 1000 = 48.4 → 48.
        val rows = oilCheckRows(listOf(check(20_142, 80, 134_100), check(20_100, 95, 131_000)))
        assertEquals(48, rows.first().delta?.mlPer1000Km)
        assertNull(rows.first().previousMlPer1000Km)

        // A top-up (level rose) and a standing interval carry no rate.
        val topped = oilCheckRows(listOf(check(20_200, 95, 138_000), check(20_142, 80, 134_100)))
        assertNull(topped.first().delta?.mlPer1000Km)
        val parked = oilCheckRows(listOf(check(20_200, 60, 134_100), check(20_142, 80, 134_100)))
        assertNull(parked.first().delta?.mlPer1000Km)
    }

    @Test
    fun eachIntervalComparesAgainstTheOneBeforeIt() {
        val rows =
            oilCheckRows(
                listOf(
                    check(20_184, 65, 137_000), // −15% over 2,900 → 52; previous rate is the middle interval's 48
                    check(20_142, 80, 134_100), // −15% over 3,100 → 48; previous rate 17 → +31
                    check(20_100, 95, 131_000), // −5% over 3,000 → 17; no previous → null
                    check(20_058, 100, 128_000), // baseline row, no delta
                ),
            )
        assertEquals(listOf(52, 48, 17), rows.take(3).map { row -> row.delta?.mlPer1000Km })
        assertEquals(48, rows[0].previousMlPer1000Km)
        assertEquals(17, rows[1].previousMlPer1000Km)
        assertNull(rows[2].previousMlPer1000Km)
        assertNull(rows[3].delta)
    }

    @Test
    fun rateShowsOnlyAfter1000KmOfStatistics_computedExactlyAtTheBoundary() {
        // The math is always honest; the SHOWING waits for 1000 km: a 154-km
        // hop stays rateless (and the interval after it has nothing to
        // compare against), exactly 1000 km already shows.
        val rows =
            oilCheckRows(
                listOf(
                    check(20_300, 20, 35_154), // 5 000 km, −60% → 120 ml/1000 km
                    check(20_200, 80, 30_154), // exactly 1000 km, −20% → 200
                    check(20_150, 100, 29_154), // 154 km → suppressed
                    check(20_100, 100, 28_000),
                ),
            )
        assertEquals(120, rows[0].delta?.mlPer1000Km)
        assertEquals(200, rows[0].previousMlPer1000Km)
        assertEquals(200, rows[1].delta?.mlPer1000Km)
        assertNull(rows[1].previousMlPer1000Km)
        assertNull(rows[2].delta?.mlPer1000Km)
    }

    @Test
    fun rateWithoutOdometerIsNull() {
        val rows = oilCheckRows(listOf(check(20_200, 60, null), check(20_142, 80, 134_100)))
        assertNull(rows.first().delta?.mlPer1000Km)
    }

    @Test
    fun deltaAfterCheckWithoutOdometer_usesThatPreviousCheck() {
        val dayX = LocalDate.of(2026, 3, 1).toEpochDay()
        val dayY = LocalDate.of(2026, 3, 21).toEpochDay()
        val rows =
            oilCheckRows(
                listOf(
                    check(dayY, 60, 105_000),
                    check(dayX, 80, null),
                ),
            )
        assertEquals(-20, rows[0].delta?.levelPercent)
        assertEquals(20L, rows[0].delta?.days)
        assertNull(rows[0].delta?.km)
        assertNull(rows[0].delta?.mlPer1000Km)
        assertNull(rows[1].delta)
    }

    @Test
    fun deltaUsesImmediateCheckWithoutKm_notOlderCheckWithKm_regardlessOfInputOrder() {
        val day1 = LocalDate.of(2026, 2, 1).toEpochDay()
        val day2 = LocalDate.of(2026, 3, 1).toEpochDay()
        val day3 = LocalDate.of(2026, 4, 1).toEpochDay()
        // Passed oldest-first: rows must still resolve predecessors by date.
        val rows =
            oilCheckRows(
                listOf(
                    check(day1, 100, 100_000),
                    check(day2, 80, null),
                    check(day3, 60, 103_000),
                ),
            )
        assertEquals(listOf(day3, day2, day1), rows.map { it.check.epochDay })
        assertEquals(-20, rows[0].delta?.levelPercent)
        assertEquals(31L, rows[0].delta?.days)
        assertNull(rows[0].delta?.km)
        assertEquals(-20, rows[1].delta?.levelPercent)
        assertEquals(28L, rows[1].delta?.days)
        assertNull(rows[1].delta?.km)
        assertNull(rows[2].delta)
    }

    private fun check(
        epochDay: Long,
        levelPercent: Int,
        odometerKm: Int?,
    ): OilCheckEntity =
        OilCheckEntity(vehicleId = 1L, epochDay = epochDay, odometerKm = odometerKm, levelPercent = levelPercent)
}
