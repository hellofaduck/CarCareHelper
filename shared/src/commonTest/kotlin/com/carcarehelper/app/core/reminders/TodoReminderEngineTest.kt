package com.carcarehelper.app.core.reminders

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The to-do branch of [ReminderEngine]: a [TodoReminderInput] fires once its
 * lead window opens — the due day's local midnight pulled back by the lead —
 * and never escalates. The expected trigger is computed here with the same
 * kotlinx-datetime API the engine uses, so the tests stay timezone-agnostic.
 */
class TodoReminderEngineTest {
    private val today = LocalDate(2026, 6, 15)
    private val dueEpochDay = 20_800L
    private val leadMinutes = 24 * 60

    private fun input(
        todoId: Long = 1L,
        dueEpochDay: Long = 20_800L,
        leadMinutes: Int = 24 * 60,
    ) = TodoReminderInput(
        todoId = todoId,
        title = "Check tire pressure",
        dueAtEpochDay = dueEpochDay,
        remindBeforeMinutes = leadMinutes,
    )

    /** The exact trigger the engine computes: local midnight − lead, in ms. */
    private fun triggerMillis(
        dueEpochDay: Long,
        leadMinutes: Int,
    ): Long =
        LocalDate
            .fromEpochDays(dueEpochDay.toInt())
            .atStartOfDayIn(TimeZone.currentSystemDefault())
            .toEpochMilliseconds() - leadMinutes * 60_000L

    /** Todo-only evaluation; a single input yields 0..1 reminders. */
    private fun evaluateTodo(
        todo: TodoReminderInput,
        nowEpochMillis: Long,
    ): Reminder? =
        ReminderEngine
            .evaluate(
                parts = emptyList(),
                insurances = emptyList(),
                today = today,
                currentKm = 0,
                todos = listOf(todo),
                nowEpochMillis = nowEpochMillis,
            ).singleOrNull()

    @Test
    fun silentBeforeTrigger_firesAtAndAfterIt() {
        val todo = input()
        val trigger = triggerMillis(dueEpochDay, leadMinutes)

        assertNull(evaluateTodo(todo, trigger - 1), "one millisecond early must stay silent")
        assertNotNull(evaluateTodo(todo, trigger), "the lead window opens exactly at the trigger")
        assertNotNull(evaluateTodo(todo, trigger + 60_000L), "stays due afterwards")
    }

    @Test
    fun reminderCarriesTodoIdentityDuePointAndBasis() {
        val fired = evaluateTodo(input(todoId = 7L), triggerMillis(dueEpochDay, leadMinutes))
        assertNotNull(fired)

        assertEquals("todo:7:due", fired.key)
        assertEquals("due", fired.level)
        assertEquals("todo:7", fired.subjectKey)
        assertEquals(dueEpochDay, fired.dueAtEpochDay)
        assertEquals("Check tire pressure", fired.name)
        assertNull(fired.threshold)
        assertNull(fired.dueAtKm)
        assertEquals("$dueEpochDay|$leadMinutes", fired.basis)
        assertEquals("todo:7:due#$dueEpochDay|$leadMinutes", fired.shownKey)
    }

    @Test
    fun defaultNowEpochMillisKeepsEveryTodoSilent() {
        val todos = listOf(input(todoId = 1L), input(todoId = 2L))

        val reminders =
            ReminderEngine.evaluate(
                parts = emptyList(),
                insurances = emptyList(),
                today = today,
                currentKm = 0,
                todos = todos,
            )

        assertTrue(reminders.isEmpty(), "the 0L default clock must keep every to-do silent")
    }

    @Test
    fun multiDayLeadOpensWindowExactlyLeadBeforeDueMidnight() {
        val threeDayLead = 3 * 24 * 60
        val todo = input(leadMinutes = threeDayLead)
        val trigger = triggerMillis(dueEpochDay, threeDayLead)

        // The window opens exactly three days before the due day's midnight.
        val dueMidnight =
            LocalDate
                .fromEpochDays(dueEpochDay.toInt())
                .atStartOfDayIn(TimeZone.currentSystemDefault())
                .toEpochMilliseconds()
        assertEquals(3 * 24 * 60 * 60_000L, dueMidnight - trigger)

        assertNull(evaluateTodo(todo, trigger - 1))
        assertNotNull(evaluateTodo(todo, trigger))
    }
}
