package com.carcarehelper.app.ui.timeline

import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.OilCheckEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * Pure row-builder tests for [timelineRows]: matching odometer readings with
 * oil checks by (epochDay, km) and computing [TimelineRow.OilCheckChange.levelDeltaPercent]
 * against the previous check by date across ALL checks (with or without km).
 */
class TimelineRowTest {
    @Test
    fun oilCheckChange_usesPreviousCheckWithoutOdometerForDelta() {
        val dayX = LocalDate.of(2026, 3, 1).toEpochDay()
        val dayY = LocalDate.of(2026, 3, 21).toEpochDay()
        val rows =
            timelineRows(
                operations = emptyList(),
                odometerChanges = listOf(odometerEntry(dayY, 105_000)),
                oilChecks =
                    listOf(
                        oilCheck(id = 2L, epochDay = dayY, odometerKm = 105_000, levelPercent = 60),
                        oilCheck(id = 1L, epochDay = dayX, odometerKm = null, levelPercent = 80),
                    ),
            )

        val combined = rows.filterIsInstance<TimelineRow.OilCheckChange>()
        assertEquals(1, combined.size)
        assertEquals(dayY, combined[0].epochDay)
        assertEquals(105_000, combined[0].km)
        assertEquals(60, combined[0].levelPercent)
        assertEquals(-20, combined[0].levelDeltaPercent)
    }

    @Test
    fun oilCheckChange_usesImmediateCheckWithoutKm_notOlderCheckWithKm() {
        val day1 = LocalDate.of(2026, 2, 1).toEpochDay()
        val day2 = LocalDate.of(2026, 3, 1).toEpochDay()
        val day3 = LocalDate.of(2026, 4, 1).toEpochDay()
        val rows =
            timelineRows(
                operations = emptyList(),
                odometerChanges =
                    listOf(
                        odometerEntry(day3, 103_000),
                        odometerEntry(day1, 100_000),
                    ),
                oilChecks =
                    listOf(
                        oilCheck(id = 3L, epochDay = day3, odometerKm = 103_000, levelPercent = 60),
                        oilCheck(id = 2L, epochDay = day2, odometerKm = null, levelPercent = 80),
                        oilCheck(id = 1L, epochDay = day1, odometerKm = 100_000, levelPercent = 100),
                    ),
            )

        val combined = rows.filterIsInstance<TimelineRow.OilCheckChange>()
        // day3 compares against day2 (80%, no km) -> -20, not against day1 (100%) -> -40.
        assertEquals(listOf(day3 to -20, day1 to null), combined.map { it.epochDay to it.levelDeltaPercent })
    }

    @Test
    fun oilCheckChange_ordersByDateRegardlessOfInputOrder_andKeepsUnmatchedOdometerPlain() {
        val dayX = LocalDate.of(2026, 3, 1).toEpochDay()
        val dayY = LocalDate.of(2026, 3, 21).toEpochDay()
        val rows =
            timelineRows(
                operations = emptyList(),
                odometerChanges =
                    listOf(
                        odometerEntry(dayY, 105_000),
                        odometerEntry(dayX, 102_000),
                    ),
                // Oldest-first order on purpose: predecessor must still be resolved by date.
                oilChecks =
                    listOf(
                        oilCheck(id = 1L, epochDay = dayX, odometerKm = null, levelPercent = 80),
                        oilCheck(id = 2L, epochDay = dayY, odometerKm = 105_000, levelPercent = 60),
                    ),
            )

        val combined = rows.filterIsInstance<TimelineRow.OilCheckChange>()
        assertEquals(1, combined.size)
        assertEquals(dayY, combined[0].epochDay)
        assertEquals(-20, combined[0].levelDeltaPercent)

        // The odometer reading on dayX does not match the km-less check on dayX.
        val plainOdometer = rows.filterIsInstance<TimelineRow.OdometerChange>()
        assertEquals(listOf(dayX to 102_000), plainOdometer.map { it.epochDay to it.entry.km })
    }

    @Test
    fun oilCheckChange_topUpAfterCheckWithoutKm_hasPositiveDelta() {
        val dayX = LocalDate.of(2026, 5, 1).toEpochDay()
        val dayY = LocalDate.of(2026, 5, 10).toEpochDay()
        val rows =
            timelineRows(
                operations = emptyList(),
                odometerChanges = listOf(odometerEntry(dayY, 110_000)),
                oilChecks =
                    listOf(
                        oilCheck(id = 2L, epochDay = dayY, odometerKm = 110_000, levelPercent = 100),
                        oilCheck(id = 1L, epochDay = dayX, odometerKm = null, levelPercent = 40),
                    ),
            )

        val combined = rows.filterIsInstance<TimelineRow.OilCheckChange>()
        assertEquals(1, combined.size)
        assertEquals(60, combined[0].levelDeltaPercent)
    }

    @Test
    fun oilCheckChange_firstCheckEver_hasNullDelta() {
        val day = LocalDate.of(2026, 5, 1).toEpochDay()
        val rows =
            timelineRows(
                operations = emptyList(),
                odometerChanges = listOf(odometerEntry(day, 100_000)),
                oilChecks = listOf(oilCheck(id = 1L, epochDay = day, odometerKm = 100_000, levelPercent = 80)),
            )

        val combined = rows.filterIsInstance<TimelineRow.OilCheckChange>()
        assertEquals(1, combined.size)
        assertNull(combined[0].levelDeltaPercent)
    }

    private fun odometerEntry(
        epochDay: Long,
        km: Int,
    ): OdometerEntryEntity = OdometerEntryEntity(vehicleId = 1L, epochDay = epochDay, km = km)

    private fun oilCheck(
        id: Long,
        epochDay: Long,
        odometerKm: Int?,
        levelPercent: Int,
    ): OilCheckEntity =
        OilCheckEntity(
            id = id,
            vehicleId = 1L,
            epochDay = epochDay,
            odometerKm = odometerKm,
            levelPercent = levelPercent,
        )
}
