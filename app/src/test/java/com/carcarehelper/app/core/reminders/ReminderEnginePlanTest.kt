package com.carcarehelper.app.core.reminders

import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.core.wear.WearThreshold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * The plan-item half of [ReminderEngine]: a plan's badge thresholds (overdue
 * past its date or at its odometer, «soon» within 14 days of the date) are
 * what the notification side now shares with the Plan tab, so the label the
 * user sees and the notification they get are the same computation.
 */
class ReminderEnginePlanTest {
    private val today = LocalDate.of(2026, 6, 15)

    /** A plan input with an optional due point; [dueEpochDay]/[dueKm] may both be null. */
    private fun plan(
        id: Long,
        dueEpochDay: Long? = null,
        dueKm: Int? = null,
    ): PlannedMaintenanceInput = PlannedMaintenanceInput(id, "Plan", dueEpochDay, dueKm)

    private fun evaluate(vararg plans: PlannedMaintenanceInput): List<Reminder> =
        ReminderEngine.evaluate(
            parts = emptyList(),
            insurances = emptyList(),
            today = today.toKdx(),
            currentKm = 50_000,
            plans = plans.toList(),
        )

    @Test
    fun pastItsDate_isOverdue() {
        val reminder = evaluate(plan(id = 1, dueEpochDay = today.toEpochDay() - 1)).single()

        assertEquals(WearThreshold.OVERDUE, reminder.threshold)
        assertEquals("plan:1:OVERDUE", reminder.key)
        assertEquals("plan:1", reminder.subjectKey)
        assertEquals("${today.toEpochDay() - 1}", reminder.basis)
        assertEquals(today.toEpochDay() - 1, reminder.dueAtEpochDay)
    }

    @Test
    fun reachedItsOdometer_isOverdue_evenWithoutADate() {
        val reminder = evaluate(plan(id = 2, dueKm = 50_000)).single()

        assertEquals(WearThreshold.OVERDUE, reminder.threshold)
        assertNull(reminder.dueAtEpochDay)
        assertEquals(50_000, reminder.dueAtKm)
    }

    @Test
    fun withinFourteenDays_isApproaching() {
        val reminder = evaluate(plan(id = 3, dueEpochDay = today.toEpochDay() + 14)).single()

        assertEquals(WearThreshold.APPROACHING, reminder.threshold)
    }

    @Test
    fun furtherOut_staysQuiet() {
        assertNull(evaluate(plan(id = 4, dueEpochDay = today.toEpochDay() + 15)).firstOrNull())
    }

    @Test
    fun withoutAnyDuePoint_isNeverRemindedAbout() {
        assertNull(evaluate(plan(id = 5)).firstOrNull())
    }

    @Test
    fun reDatingThePlan_changesTheBasis_soTheNextCycleNotifiesAgain() {
        val before = evaluate(plan(id = 6, dueEpochDay = today.toEpochDay() + 10)).single()
        val after = evaluate(plan(id = 6, dueEpochDay = today.toEpochDay() - 2)).single()

        assertEquals("plan:6:APPROACHING", before.key)
        assertEquals("plan:6:OVERDUE", after.key)
        assertEquals(before.subjectKey, after.subjectKey)
        assertEquals("${today.toEpochDay() + 10}", before.basis)
        assertEquals("${today.toEpochDay() - 2}", after.basis)
    }

    @Test
    fun shownKey_carriesTheBasis_andBaseKeyOfStripsIt() {
        val reminder = evaluate(plan(id = 7, dueEpochDay = today.toEpochDay() + 3)).single()

        assertEquals("plan:7:APPROACHING#${today.toEpochDay() + 3}", reminder.shownKey)
        assertEquals("plan:7:APPROACHING", Reminder.baseKeyOf(reminder.shownKey))
    }
}
