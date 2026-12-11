package com.carcarehelper.app.core.reminders

import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.core.wear.WearThreshold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReminderEngineTest {
    private val today: LocalDate = LocalDate.of(2026, 6, 15)

    private fun part(
        id: Long = 1L,
        name: String = "Engine oil",
        installedEpochDay: Long? = null,
        installedKm: Int? = null,
        intervalKm: Int? = null,
        intervalMonths: Int? = null,
    ) = PartReminderInput(
        partId = id,
        name = name,
        installedEpochDay = installedEpochDay,
        installedKm = installedKm,
        intervalKm = intervalKm,
        intervalMonths = intervalMonths,
    )

    private fun evaluatePart(
        part: PartReminderInput,
        currentKm: Int = 0,
    ): List<Reminder> = ReminderEngine.evaluate(listOf(part), emptyList(), today.toKdx(), currentKm)

    @Test
    fun part_exactlyEightyPercentKm_approaching() {
        val reminders =
            evaluatePart(
                part(installedKm = 20_000, intervalKm = 10_000),
                currentKm = 28_000,
            )
        assertEquals(listOf("part:1:APPROACHING"), reminders.map { it.key })
        val reminder = reminders.single()
        assertEquals(WearThreshold.APPROACHING, reminder.threshold)
        assertEquals("Engine oil", reminder.name)
        assertEquals(30_000, reminder.dueAtKm)
        assertNull(reminder.dueAtEpochDay)
        assertNull(reminder.level)
    }

    @Test
    fun part_justBelowEightyPercentKm_silent() {
        val reminders =
            evaluatePart(
                part(installedKm = 20_000, intervalKm = 10_000),
                currentKm = 27_999,
            )
        assertTrue(reminders.isEmpty())
    }

    @Test
    fun part_exactlyNinetyFivePercentKm_critical() {
        val reminders =
            evaluatePart(
                part(installedKm = 20_000, intervalKm = 10_000),
                currentKm = 29_500,
            )
        assertEquals(WearThreshold.CRITICAL, reminders.single().threshold)
        assertEquals("part:1:CRITICAL", reminders.single().key)
    }

    @Test
    fun part_overKmInterval_overdue() {
        val reminders =
            evaluatePart(
                part(installedKm = 20_000, intervalKm = 10_000),
                currentKm = 30_001,
            )
        assertEquals(WearThreshold.OVERDUE, reminders.single().threshold)
    }

    @Test
    fun part_overdueByTimeOnly() {
        // Installed 190 days ago with a 6-month interval: due 2026-06-07, already past.
        val reminders =
            evaluatePart(
                part(installedEpochDay = today.minusDays(190).toEpochDay(), intervalMonths = 6),
            )
        val reminder = reminders.single()
        assertEquals(WearThreshold.OVERDUE, reminder.threshold)
        assertEquals("part:1:OVERDUE", reminder.key)
        assertEquals(LocalDate.of(2026, 6, 7).toEpochDay(), reminder.dueAtEpochDay)
        assertNull(reminder.dueAtKm)
    }

    @Test
    fun part_timeDimensionWins_overKm() {
        // Distance fraction 0.5, time fraction 300/365 ≈ 0.82 → APPROACHING via time.
        val reminders =
            evaluatePart(
                part(
                    installedEpochDay = today.minusDays(300).toEpochDay(),
                    installedKm = 20_000,
                    intervalKm = 10_000,
                    intervalMonths = 12,
                ),
                currentKm = 25_000,
            )
        val reminder = reminders.single()
        assertEquals(WearThreshold.APPROACHING, reminder.threshold)
        assertEquals(30_000, reminder.dueAtKm)
        assertEquals(LocalDate.of(2026, 8, 19).toEpochDay(), reminder.dueAtEpochDay)
    }

    @Test
    fun part_overdueEmitsOnlyCurrentLevel() {
        // Straight past the interval: exactly one reminder, not APPROACHING+CRITICAL+OVERDUE.
        val reminders =
            evaluatePart(
                part(id = 7, installedKm = 20_000, intervalKm = 10_000),
                currentKm = 45_000,
            )
        assertEquals(listOf("part:7:OVERDUE"), reminders.map { it.key })
    }

    @Test
    fun part_withoutIntervals_skipped() {
        val reminders = evaluatePart(part(installedKm = 20_000, installedEpochDay = today.toEpochDay() - 100))
        assertTrue(reminders.isEmpty())
    }

    @Test
    fun part_kmIntervalWithoutInstalledKm_skipped() {
        val reminders = evaluatePart(part(intervalKm = 10_000, installedEpochDay = today.toEpochDay() - 400))
        assertTrue(reminders.isEmpty())
    }

    @Test
    fun part_monthsIntervalWithoutInstallDate_skipped() {
        val reminders =
            evaluatePart(part(installedKm = 20_000, intervalMonths = 12), currentKm = 40_000)
        assertTrue(reminders.isEmpty())
    }

    @Test
    fun part_nonPositiveInterval_treatedAsUntracked() {
        val reminders =
            evaluatePart(part(installedKm = 20_000, intervalKm = 0), currentKm = 90_000)
        assertTrue(reminders.isEmpty())
    }

    @Test
    fun insurance_exactlyThirtyDays_level30() {
        val end = today.plusDays(30).toEpochDay()
        val reminders =
            ReminderEngine.evaluate(
                parts = emptyList(),
                insurances = listOf(InsuranceReminderInput(insuranceId = 5, label = "OSAGO", endEpochDay = end)),
                today = today.toKdx(),
                currentKm = 0,
            )
        val reminder = reminders.single()
        assertEquals("insurance:5:30", reminder.key)
        assertEquals("30", reminder.level)
        assertEquals("OSAGO", reminder.name)
        assertEquals(end, reminder.dueAtEpochDay)
        assertNull(reminder.threshold)
        assertNull(reminder.dueAtKm)
    }

    @Test
    fun insurance_exactlyFourteenDays_level14() {
        val end = today.plusDays(14).toEpochDay()
        val reminders =
            ReminderEngine.evaluate(
                parts = emptyList(),
                insurances = listOf(InsuranceReminderInput(insuranceId = 5, label = "OSAGO", endEpochDay = end)),
                today = today.toKdx(),
                currentKm = 0,
            )
        assertEquals("14", reminders.single().level)
    }

    @Test
    fun insurance_exactlyThreeDays_level3() {
        val end = today.plusDays(3).toEpochDay()
        val reminders =
            ReminderEngine.evaluate(
                parts = emptyList(),
                insurances = listOf(InsuranceReminderInput(insuranceId = 5, label = "OSAGO", endEpochDay = end)),
                today = today.toKdx(),
                currentKm = 0,
            )
        assertEquals("insurance:5:3", reminders.single().key)
    }

    @Test
    fun insurance_lastDay_level3() {
        val end = today.toEpochDay()
        val reminders =
            ReminderEngine.evaluate(
                parts = emptyList(),
                insurances = listOf(InsuranceReminderInput(insuranceId = 5, label = "OSAGO", endEpochDay = end)),
                today = today.toKdx(),
                currentKm = 0,
            )
        assertEquals("3", reminders.single().level)
    }

    @Test
    fun insurance_overdue_levelOverdue() {
        val end = today.minusDays(1).toEpochDay()
        val reminders =
            ReminderEngine.evaluate(
                parts = emptyList(),
                insurances = listOf(InsuranceReminderInput(insuranceId = 5, label = "OSAGO", endEpochDay = end)),
                today = today.toKdx(),
                currentKm = 0,
            )
        assertEquals("insurance:5:overdue", reminders.single().key)
        assertEquals("overdue", reminders.single().level)
    }

    @Test
    fun insurance_thirtyOneDaysLeft_silent() {
        val end = today.plusDays(31).toEpochDay()
        val reminders =
            ReminderEngine.evaluate(
                parts = emptyList(),
                insurances = listOf(InsuranceReminderInput(insuranceId = 5, label = "OSAGO", endEpochDay = end)),
                today = today.toKdx(),
                currentKm = 0,
            )
        assertTrue(reminders.isEmpty())
    }

    @Test
    fun keys_areStableAcrossEvaluations() {
        val partInput = part(id = 3, installedKm = 10_000, intervalKm = 5_000)
        val insuranceInput =
            InsuranceReminderInput(insuranceId = 9, label = "OSAGO", endEpochDay = today.toEpochDay() + 10)
        val first =
            ReminderEngine.evaluate(listOf(partInput), listOf(insuranceInput), today.toKdx(), currentKm = 14_750)
        val second =
            ReminderEngine.evaluate(listOf(partInput), listOf(insuranceInput), today.toKdx(), currentKm = 14_750)
        assertEquals(first.map { it.key }, second.map { it.key })
        assertEquals(listOf("part:3:CRITICAL", "insurance:9:14"), first.map { it.key })
    }

    @Test
    fun evaluate_mixedInputs_partsThenInsurances() {
        val reminders =
            ReminderEngine.evaluate(
                parts = listOf(part(id = 1, installedKm = 0, intervalKm = 10_000)),
                insurances =
                    listOf(
                        InsuranceReminderInput(insuranceId = 2, label = "OSAGO", endEpochDay = today.toEpochDay() + 3),
                    ),
                today = today.toKdx(),
                currentKm = 9_000,
            )
        assertEquals(listOf("part:1:APPROACHING", "insurance:2:3"), reminders.map { it.key })
    }
}
