package com.carcarehelper.app.core.tires

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [TireMileage.lifetimeKm]: a set swapped every season keeps what it ran in
 * every cycle, not only in its latest span. The invented history below is
 * two closed seasons plus a third one still running.
 */
class TireLifetimeKmTest {
    private val history =
        listOf(
            TireHistoryPoint(epochDay = 19_000, installed = true, km = 30_000),
            TireHistoryPoint(epochDay = 19_180, installed = false, km = 36_000),
            TireHistoryPoint(epochDay = 19_540, installed = true, km = 45_000),
            TireHistoryPoint(epochDay = 19_720, installed = false, km = 52_000),
            TireHistoryPoint(epochDay = 19_900, installed = true, km = 60_000),
        )

    @Test
    fun everyCycleIsSummed_plusTheOpenOne() {
        // 6,000 + 7,000 + 8,000.
        assertEquals(21_000, TireMileage.lifetimeKm(history, openCycleEndKm = 68_000))
        assertEquals(3, TireMileage.installCount(history))
    }

    @Test
    fun closedHistory_isFrozen_whateverTheOdometerNow() {
        val closed = history.dropLast(1)

        assertEquals(13_000, TireMileage.lifetimeKm(closed, openCycleEndKm = 999_999))
        assertEquals(13_000, TireMileage.lifetimeKm(closed, openCycleEndKm = null))
    }

    @Test
    fun aCycleCountsOnlyWithBothOdometers_neverNegatively() {
        val spotty =
            listOf(
                TireHistoryPoint(epochDay = 19_000, installed = true, km = null),
                TireHistoryPoint(epochDay = 19_180, installed = false, km = 36_000),
                TireHistoryPoint(epochDay = 19_540, installed = true, km = 45_000),
                TireHistoryPoint(epochDay = 19_720, installed = false, km = 40_000),
                TireHistoryPoint(epochDay = 19_900, installed = true, km = 60_000),
                TireHistoryPoint(epochDay = 20_100, installed = false, km = 66_000),
            )

        assertEquals(6_000, TireMileage.lifetimeKm(spotty, openCycleEndKm = 80_000))
    }

    @Test
    fun historyIsReadInDateOrder_installsBeforeRemovalsOnTheSameDay() {
        val shuffled = history.reversed()

        assertEquals(21_000, TireMileage.lifetimeKm(shuffled, openCycleEndKm = 68_000))
    }

    @Test
    fun nothingCountable_isNull() {
        assertNull(TireMileage.lifetimeKm(emptyList(), openCycleEndKm = 68_000))
        val noOdometers =
            listOf(
                TireHistoryPoint(epochDay = 19_000, installed = true, km = null),
                TireHistoryPoint(epochDay = 19_180, installed = false, km = null),
            )
        assertNull(TireMileage.lifetimeKm(noOdometers, openCycleEndKm = 68_000))
    }

    @Test
    fun openCycleWithoutAnEnd_contributesNothing() {
        val twoClosedAndOneOpen = history
        val end = TireMileage.lifetimeKm(twoClosedAndOneOpen, openCycleEndKm = null)

        assertEquals(13_000, end)
    }

    @Test
    fun singleSpan_matchesTheClassicMileage() {
        val span =
            listOf(
                TireHistoryPoint(epochDay = 19_900, installed = true, km = 100_000),
                TireHistoryPoint(epochDay = 20_100, installed = false, km = 131_000),
            )

        assertEquals(31_000, TireMileage.lifetimeKm(span, openCycleEndKm = 999_999))
    }
}
