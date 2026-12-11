package com.carcarehelper.app.core.reminders

import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.core.wear.WearThreshold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The oil check subject of [ReminderEngine]: wear from the last recorded
 * check on its two dimensions (days since the check, kilometres since its
 * odometer), subject/basis shape for the decision store, and the
 * "no check → no reminder" contract (the caller simply passes no input).
 */
class OilReminderEngineTest {
    private val today: LocalDate = LocalDate.of(2026, 6, 15)

    private fun oil(
        vehicleId: Long = 1L,
        lastCheckDaysAgo: Long,
        intervalDays: Int = 14,
        lastCheckKm: Int? = null,
        intervalKm: Int? = null,
    ) = OilReminderInput(
        vehicleId = vehicleId,
        label = "Check the oil level",
        lastCheckEpochDay = today.minusDays(lastCheckDaysAgo).toEpochDay(),
        intervalDays = intervalDays,
        lastCheckKm = lastCheckKm,
        intervalKm = intervalKm,
    )

    private fun evaluateOil(
        input: OilReminderInput?,
        currentKm: Int = 0,
    ): List<Reminder> =
        ReminderEngine.evaluate(
            parts = emptyList(),
            insurances = emptyList(),
            today = today.toKdx(),
            currentKm = currentKm,
            oil = listOfNotNull(input),
        )

    @Test
    fun oil_exactlyEightyPercentOfInterval_approaching() {
        val reminders = evaluateOil(oil(lastCheckDaysAgo = 12, intervalDays = 15))
        val reminder = reminders.single()
        assertEquals("oil:1:APPROACHING", reminder.key)
        assertEquals(WearThreshold.APPROACHING, reminder.threshold)
        assertEquals("Check the oil level", reminder.name)
        assertNull(reminder.level)
        assertNull(reminder.dueAtKm)
        assertEquals(today.toEpochDay() + 3, reminder.dueAtEpochDay)
    }

    @Test
    fun oil_justBelowEightyPercent_silent() {
        assertTrue(evaluateOil(oil(lastCheckDaysAgo = 11, intervalDays = 15)).isEmpty())
    }

    @Test
    fun oil_exactlyAtTheInterval_stillApproaching() {
        // 14 of 14 days: fraction 1.0 is not "past" the interval yet.
        val reminders = evaluateOil(oil(lastCheckDaysAgo = 14, intervalDays = 14))
        assertEquals(WearThreshold.APPROACHING, reminders.single().threshold)
    }

    @Test
    fun oil_pastTheInterval_overdue() {
        val reminders = evaluateOil(oil(lastCheckDaysAgo = 15, intervalDays = 14))
        val reminder = reminders.single()
        assertEquals(WearThreshold.OVERDUE, reminder.threshold)
        assertEquals("oil:1:OVERDUE", reminder.key)
    }

    @Test
    fun oil_longPast_staysOverdue_neverCritical() {
        val reminders = evaluateOil(oil(lastCheckDaysAgo = 90, intervalDays = 14))
        assertEquals(WearThreshold.OVERDUE, reminders.single().threshold)
    }

    @Test
    fun oil_futureDatedCheck_silent() {
        assertTrue(evaluateOil(oil(lastCheckDaysAgo = -3, intervalDays = 14)).isEmpty())
    }

    @Test
    fun oil_nonPositiveInterval_untracked() {
        assertTrue(evaluateOil(oil(lastCheckDaysAgo = 90, intervalDays = 0)).isEmpty())
    }

    @Test
    fun oil_subjectAndBasis_carryCheckAndInterval() {
        val lastCheck = today.minusDays(20).toEpochDay()
        // 20 of 24 days ≈ 83% — approaching, so a reminder exists to inspect.
        val input =
            OilReminderInput(
                vehicleId = 7,
                label = "Check the oil level",
                lastCheckEpochDay = lastCheck,
                intervalDays = 24,
            )
        val reminder = ReminderEngine.evaluate(emptyList(), emptyList(), today.toKdx(), 0, listOf(input)).single()
        assertEquals("oil:7", reminder.subjectKey)
        assertEquals("$lastCheck|24", reminder.basis)
    }

    @Test
    fun oil_noInputPassed_noReminder() {
        // The worker feeds an input only when BOTH a config row and a check
        // exist; nothing to feed, nothing to remind about.
        assertTrue(evaluateOil(input = null).isEmpty())
    }

    @Test
    fun oilKm_pastTheInterval_overdue_withDueKm() {
        // 10,500 of 10,000 km covered since the check: overdue, and the same
        // gentle thresholds as the time dimension — never CRITICAL in between.
        val lastCheckDaysAgo = 1L
        val reminder =
            evaluateOil(
                oil(lastCheckDaysAgo = lastCheckDaysAgo, intervalKm = 10_000, lastCheckKm = 100_000),
                currentKm = 110_500,
            ).single()
        assertEquals(WearThreshold.OVERDUE, reminder.threshold)
        assertEquals("oil:1:OVERDUE", reminder.key)
        assertEquals(110_000, reminder.dueAtKm)
        assertEquals(today.minusDays(lastCheckDaysAgo).plusDays(14).toEpochDay(), reminder.dueAtEpochDay)
    }

    @Test
    fun oilKm_exactlyEightyPercent_approaching() {
        val reminder =
            evaluateOil(
                oil(lastCheckDaysAgo = 1, intervalKm = 10_000, lastCheckKm = 100_000),
                currentKm = 108_000,
            ).single()
        assertEquals(WearThreshold.APPROACHING, reminder.threshold)
        assertEquals("oil:1:APPROACHING", reminder.key)
    }

    @Test
    fun oilKm_justBelowEightyPercent_silent() {
        assertTrue(
            evaluateOil(
                oil(lastCheckDaysAgo = 1, intervalKm = 10_000, lastCheckKm = 100_000),
                currentKm = 107_900,
            ).isEmpty(),
        )
    }

    @Test
    fun oilKm_longPast_staysOverdue_neverCritical() {
        val reminder =
            evaluateOil(
                oil(lastCheckDaysAgo = 1, intervalKm = 10_000, lastCheckKm = 100_000),
                currentKm = 140_000,
            ).single()
        assertEquals(WearThreshold.OVERDUE, reminder.threshold)
    }

    @Test
    fun oilKm_onlyTracked_dueDayStaysNull() {
        // No days cadence configured (interval 0 = untracked): the reminder
        // rides on the odometer alone and names only the due km.
        val input =
            OilReminderInput(
                vehicleId = 1,
                label = "Check the oil level",
                lastCheckEpochDay = today.minusDays(1).toEpochDay(),
                intervalDays = 0,
                lastCheckKm = 100_000,
                intervalKm = 10_000,
            )
        val reminder = evaluateOil(input, currentKm = 110_500).single()
        assertEquals(WearThreshold.OVERDUE, reminder.threshold)
        assertNull(reminder.dueAtEpochDay)
        assertEquals(110_000, reminder.dueAtKm)
        // The basis skips the untracked dimension, keeping dedup stable.
        assertEquals("100000|10000", reminder.basis)
    }

    @Test
    fun oilKm_nonPositiveInterval_untracked() {
        // 40% past any sane interval, but the km cadence is off (0).
        assertTrue(
            evaluateOil(
                oil(lastCheckDaysAgo = 1, intervalKm = 0, lastCheckKm = 100_000),
                currentKm = 140_000,
            ).isEmpty(),
        )
    }

    @Test
    fun oilKm_checkWithoutOdometer_untracked() {
        // The check never carried an odometer: nothing to count km from, and
        // the days dimension is quiet — no reminder at all.
        assertTrue(
            evaluateOil(
                oil(lastCheckDaysAgo = 1, intervalKm = 10_000, lastCheckKm = null),
                currentKm = 140_000,
            ).isEmpty(),
        )
    }

    @Test
    fun oilKm_currentKmBehindTheCheck_silent() {
        // The odometer log is behind the check's reading (a check recorded on
        // top of a stale log): negative distance counts as zero progress.
        assertTrue(
            evaluateOil(
                oil(lastCheckDaysAgo = 1, intervalKm = 10_000, lastCheckKm = 120_000),
                currentKm = 110_000,
            ).isEmpty(),
        )
    }

    @Test
    fun oilKm_moreWornDimensionWins() {
        // Days quiet (8 of 15 ≈ 53%), km at 85%: the km dimension drives the
        // reminder to APPROACHING.
        val input = oil(lastCheckDaysAgo = 8, intervalDays = 15, intervalKm = 10_000, lastCheckKm = 100_000)
        assertEquals(
            WearThreshold.APPROACHING,
            evaluateOil(input, currentKm = 108_500).single().threshold,
        )
        // The same input just below BOTH cuts stays silent.
        assertTrue(evaluateOil(input, currentKm = 107_900).isEmpty())
    }

    @Test
    fun oilKm_subjectAndBasis_carryBothDimensions() {
        val lastCheckDaysAgo = 12L
        val lastCheckEpochDay = today.minusDays(lastCheckDaysAgo).toEpochDay()
        val input =
            oil(
                vehicleId = 7,
                lastCheckDaysAgo = lastCheckDaysAgo,
                intervalDays = 15,
                lastCheckKm = 100_000,
                intervalKm = 10_000,
            )
        val reminder = evaluateOil(input, currentKm = 108_000).single()
        assertEquals("oil:7", reminder.subjectKey)
        assertEquals("$lastCheckEpochDay|15|100000|10000", reminder.basis)
        assertEquals(110_000, reminder.dueAtKm)
    }

    @Test
    fun oilKm_nullIntervalKm_behavesExactlyAsBefore() {
        // The pre-v8 shape: config carries no km interval — the reminder is
        // time-only whatever the odometer does.
        val input = oil(lastCheckDaysAgo = 12, intervalDays = 15, lastCheckKm = 100_000, intervalKm = null)
        val reminder = evaluateOil(input, currentKm = 200_000).single()
        assertEquals(WearThreshold.APPROACHING, reminder.threshold)
        assertNull(reminder.dueAtKm)
        val lastCheckEpochDay = today.minusDays(12).toEpochDay()
        assertEquals("$lastCheckEpochDay|15", reminder.basis)
    }
}
