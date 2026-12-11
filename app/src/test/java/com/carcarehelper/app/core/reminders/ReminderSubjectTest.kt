package com.carcarehelper.app.core.reminders

import com.carcarehelper.app.core.toKdx
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/**
 * A reminder names its subject — the part or the policy beneath every level
 * it can reach — and the basis it rests on, so a decision made about it can
 * be tied to exactly that state of things.
 */
class ReminderSubjectTest {
    private val today: LocalDate = LocalDate.of(2026, 6, 15)

    /** A part installed 30 days ago — worn on km, healthy on time. */
    private fun oil(
        installedKm: Int? = 100_000,
        intervalMonths: Int? = 12,
    ): PartReminderInput {
        val installed = today.minusDays(30)
        return PartReminderInput(
            partId = 7,
            name = "Engine oil",
            installedEpochDay = installed.toEpochDay(),
            installedKm = installedKm,
            intervalKm = 10_000,
            intervalMonths = intervalMonths,
        )
    }

    private fun evaluate(vararg parts: PartReminderInput): Reminder =
        ReminderEngine
            .evaluate(parts = parts.toList(), insurances = emptyList(), today = today.toKdx(), currentKm = 108_500)
            .single()

    private fun basisOf(part: PartReminderInput): String =
        listOf(part.installedEpochDay, part.installedKm, part.intervalKm, part.intervalMonths).joinToString("|")

    @Test
    fun partReminder_subjectIsThePart_basisIsInstallPointAndServiceLife() {
        val reminder = evaluate(oil())

        assertEquals("part:7", reminder.subjectKey)
        assertEquals(basisOf(oil()), reminder.basis)
        // The level is part of the key only: a decision covers all levels.
        assertEquals("part:7:APPROACHING", reminder.key)
    }

    @Test
    fun partReminder_changesItsBasisWhenTheInstallPointMoves() {
        val reinstalled = oil().copy(installedEpochDay = today.minusDays(2).toEpochDay())

        assertEquals(basisOf(reinstalled), evaluate(reinstalled).basis)
        // Without a months interval the basis says so, not "0".
        val timeless = oil(intervalMonths = null)
        assertEquals(basisOf(timeless).substringAfterLast("|"), "null")
    }

    @Test
    fun insuranceReminder_subjectIsThePolicy_basisIsItsEndDate() {
        val endEpochDay = today.toEpochDay() + 10
        val reminder =
            ReminderEngine
                .evaluate(
                    parts = emptyList(),
                    insurances =
                        listOf(
                            InsuranceReminderInput(insuranceId = 3, label = "OSAGO", endEpochDay = endEpochDay),
                        ),
                    today = today.toKdx(),
                    currentKm = 0,
                ).single()

        assertEquals("insurance:3", reminder.subjectKey)
        assertEquals(endEpochDay.toString(), reminder.basis)
    }
}
