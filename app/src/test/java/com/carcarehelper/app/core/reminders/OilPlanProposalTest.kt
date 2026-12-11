package com.carcarehelper.app.core.reminders

import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.core.wear.WearThreshold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * Pure JVM unit tests for [OilPlanProposalEvaluator], mirroring
 * [OilReminderEngineTest] and verifying both time and distance dimensions.
 */
class OilPlanProposalTest {
    private val today: LocalDate = LocalDate.of(2026, 6, 15)

    @Test
    fun noCheckOrNoInterval_returnsNull() {
        assertNull(
            OilPlanProposalEvaluator.evaluate(
                OilPlanProposalInput(
                    vehicleId = 1L,
                    lastCheckEpochDay = null,
                    intervalDays = 14,
                    today = today.toKdx(),
                ),
            ),
        )
        assertNull(
            OilPlanProposalEvaluator.evaluate(
                OilPlanProposalInput(
                    vehicleId = 1L,
                    lastCheckEpochDay = today.minusDays(20).toEpochDay(),
                    intervalDays = null,
                    today = today.toKdx(),
                ),
            ),
        )
    }

    @Test
    fun daysBelowThreshold_returnsNull() {
        val lastCheck = today.minusDays(11).toEpochDay()
        assertNull(
            OilPlanProposalEvaluator.evaluate(
                OilPlanProposalInput(
                    vehicleId = 1L,
                    lastCheckEpochDay = lastCheck,
                    intervalDays = 15,
                    today = today.toKdx(),
                ),
            ),
        )
    }

    @Test
    fun daysApproaching_returnsProposalWithComputedDueDay() {
        val lastCheck = today.minusDays(12).toEpochDay()
        val proposal =
            OilPlanProposalEvaluator.evaluate(
                OilPlanProposalInput(
                    vehicleId = 1L,
                    lastCheckEpochDay = lastCheck,
                    intervalDays = 15,
                    today = today.toKdx(),
                ),
            )
        assertNotNull(proposal)
        assertEquals(WearThreshold.APPROACHING, proposal?.threshold)
        assertEquals(today.plusDays(3).toEpochDay(), proposal?.dueEpochDay)
        assertNull(proposal?.dueKm)
    }

    @Test
    fun daysOverdue_returnsOverdueProposal() {
        val lastCheck = today.minusDays(20).toEpochDay()
        val proposal =
            OilPlanProposalEvaluator.evaluate(
                OilPlanProposalInput(
                    vehicleId = 1L,
                    lastCheckEpochDay = lastCheck,
                    intervalDays = 14,
                    today = today.toKdx(),
                ),
            )
        assertNotNull(proposal)
        assertEquals(WearThreshold.OVERDUE, proposal?.threshold)
        assertEquals(today.minusDays(6).toEpochDay(), proposal?.dueEpochDay)
    }

    @Test
    fun kmTrackedAndDue_returnsProposalWithComputedDueKm() {
        val proposal =
            OilPlanProposalEvaluator.evaluate(
                OilPlanProposalInput(
                    vehicleId = 1L,
                    lastCheckEpochDay = null,
                    intervalDays = null,
                    lastCheckKm = 100_000,
                    intervalKm = 10_000,
                    currentKm = 109_500,
                    today = today.toKdx(),
                ),
            )
        assertNotNull(proposal)
        // 9,500 of 10,000 km — the oil cadence's gentle cut, like the time
        // dimension: approaching, with no CRITICAL step in between.
        assertEquals(WearThreshold.APPROACHING, proposal?.threshold)
        assertNull(proposal?.dueEpochDay)
        assertEquals(110_000, proposal?.dueKm)
    }

    @Test
    fun bothDaysAndKmTracked_worstThresholdWinsAndWindowKeyTracksBoth() {
        val lastCheck = today.minusDays(5).toEpochDay()
        val proposal =
            OilPlanProposalEvaluator.evaluate(
                OilPlanProposalInput(
                    vehicleId = 1L,
                    lastCheckEpochDay = lastCheck,
                    intervalDays = 30,
                    lastCheckKm = 100_000,
                    intervalKm = 10_000,
                    currentKm = 110_500,
                    today = today.toKdx(),
                ),
            )
        assertNotNull(proposal)
        assertEquals(WearThreshold.OVERDUE, proposal?.threshold)
        assertEquals(lastCheck + 30, proposal?.dueEpochDay)
        assertEquals(110_000, proposal?.dueKm)

        val shiftedWindow =
            OilPlanProposalEvaluator.evaluate(
                OilPlanProposalInput(
                    vehicleId = 1L,
                    lastCheckEpochDay = lastCheck,
                    intervalDays = 60,
                    lastCheckKm = 100_000,
                    intervalKm = 10_000,
                    currentKm = 110_500,
                    today = today.toKdx(),
                ),
            )
        assertNotNull(shiftedWindow)
        assertNotEquals(proposal?.windowKey, shiftedWindow?.windowKey)
    }
}
