package com.carcarehelper.app.core.reminders

import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.core.wear.WearThreshold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Selection, thresholds and urgency sorting of the plan reminder cards — the
 * very engine thresholds the notifications use.
 */
class PlanRemindersTest {
    private val today = LocalDate.of(2026, 12, 4)

    @Test
    fun farFuturePlan_withoutReachedOdometer_isNotAReminder() {
        val cards =
            PlanReminders.cards(
                plans = listOf(plan(1, "ТО-6", dueEpochDay = epochDay(30), dueKm = 200_000)),
                today = today.toKdx(),
                currentKm = 100_000,
            )
        assertTrue(cards.isEmpty())
    }

    @Test
    fun planWithoutAnyDuePoint_isNotAReminder() {
        val cards =
            PlanReminders.cards(
                plans = listOf(plan(1, "Помыть машину")),
                today = today.toKdx(),
                currentKm = 100_000,
            )
        assertTrue(cards.isEmpty())
    }

    @Test
    fun pastDate_isOverdue() {
        val cards =
            PlanReminders.cards(
                plans = listOf(plan(1, "ТО", dueEpochDay = epochDay(-1))),
                today = today.toKdx(),
                currentKm = 0,
            )
        assertEquals(listOf(WearThreshold.OVERDUE), cards.map { it.threshold })
    }

    @Test
    fun reachedOdometer_isOverdue_evenWhileDateIsFarAway() {
        val cards =
            PlanReminders.cards(
                plans = listOf(plan(1, "Замена ремня", dueEpochDay = epochDay(30), dueKm = 90_000)),
                today = today.toKdx(),
                currentKm = 95_000,
            )
        assertEquals(listOf(WearThreshold.OVERDUE), cards.map { it.threshold })
    }

    @Test
    fun dueToday_isApproaching_notOverdue() {
        val cards =
            PlanReminders.cards(
                plans = listOf(plan(1, "ТО", dueEpochDay = epochDay(0))),
                today = today.toKdx(),
                currentKm = 0,
            )
        assertEquals(listOf(WearThreshold.APPROACHING), cards.map { it.threshold })
    }

    @Test
    fun soonWindow_boundaries_matchTheEngine() {
        // Day 14 is still «скоро», day 15 is quiet — the engine's PLAN_SOON_DAYS.
        val soon =
            PlanReminders.cards(
                plans = listOf(plan(1, "Скоро", dueEpochDay = epochDay(14))),
                today = today.toKdx(),
                currentKm = 0,
            )
        assertEquals(listOf(WearThreshold.APPROACHING), soon.map { it.threshold })
        val quiet =
            PlanReminders.cards(
                plans = listOf(plan(2, "Позже", dueEpochDay = epochDay(15))),
                today = today.toKdx(),
                currentKm = 0,
            )
        assertTrue(quiet.isEmpty())
        assertEquals(ReminderEngine.PLAN_SOON_DAYS, 14L)
    }

    @Test
    fun overdueFirst_thenApproachingByDueDate() {
        val cards =
            PlanReminders.cards(
                plans =
                    listOf(
                        plan(1, "Скоро +10", dueEpochDay = epochDay(10)),
                        plan(2, "Просрочено -2", dueEpochDay = epochDay(-2)),
                        plan(3, "Скоро +3", dueEpochDay = epochDay(3)),
                        plan(4, "Просрочено -7", dueEpochDay = epochDay(-7)),
                        plan(5, "Далеко +40", dueEpochDay = epochDay(40)),
                    ),
                today = today.toKdx(),
                currentKm = 100_000,
            )
        assertEquals(
            listOf("Просрочено -7", "Просрочено -2", "Скоро +3", "Скоро +10"),
            cards.map { it.title },
        )
    }

    @Test
    fun kmOnlyOverdue_goesWithTheOverdueGroup_afterDatedPlans() {
        val cards =
            PlanReminders.cards(
                plans =
                    listOf(
                        plan(1, "Скоро", dueEpochDay = epochDay(5)),
                        plan(2, "Пробег достигнут", dueKm = 100_000),
                        plan(3, "Пробег далеко", dueKm = 300_000),
                    ),
                today = today.toKdx(),
                currentKm = 150_000,
            )
        assertEquals(listOf("Пробег достигнут", "Скоро"), cards.map { it.title })
    }

    @Test
    fun sameUrgencyAndDate_tiebreakByDueKm_undatedKmLast() {
        val cards =
            PlanReminders.cards(
                plans =
                    listOf(
                        plan(1, "Без пробега", dueEpochDay = epochDay(-1)),
                        plan(2, "Пробег 50к", dueEpochDay = epochDay(-1), dueKm = 50_000),
                        plan(3, "Пробег 30к", dueEpochDay = epochDay(-1), dueKm = 30_000),
                    ),
                today = today.toKdx(),
                currentKm = 0,
            )
        assertEquals(listOf("Пробег 30к", "Пробег 50к", "Без пробега"), cards.map { it.title })
    }

    @Test
    fun planDueThreshold_isNullForQuietPlans() {
        assertNull(
            ReminderEngine.planDueThreshold(dueEpochDay = null, dueKm = null, today = today.toKdx(), currentKm = 0),
        )
        assertNull(
            ReminderEngine.planDueThreshold(
                dueEpochDay = epochDay(15),
                dueKm = null,
                today = today.toKdx(),
                currentKm = 0,
            ),
        )
    }

    @Test
    fun cardsCarryTheEngineReminderThresholds_forTheSamePlans() {
        val plans =
            listOf(
                plan(1, "Просрочено", dueEpochDay = epochDay(-1)),
                plan(2, "Скоро", dueEpochDay = epochDay(10)),
                plan(3, "Далеко", dueEpochDay = epochDay(40)),
                plan(4, "Пробег", dueKm = 90_000),
            )
        val currentKm = 95_000
        val reminders =
            ReminderEngine
                .evaluate(
                    parts = emptyList(),
                    insurances = emptyList(),
                    today = today.toKdx(),
                    currentKm = currentKm,
                    plans = plans,
                ).associateBy { it.subjectKey }
        val cards = PlanReminders.cards(plans, today.toKdx(), currentKm).associateBy { it.planId }
        assertEquals(reminders.keys, cards.keys.map { planId -> "plan:$planId" }.toSet())
        cards.forEach { (planId, card) ->
            assertEquals(reminders["plan:$planId"]?.threshold, card.threshold)
        }
    }

    private fun plan(
        id: Long,
        title: String,
        dueEpochDay: Long? = null,
        dueKm: Int? = null,
    ) = PlannedMaintenanceInput(planId = id, title = title, dueEpochDay = dueEpochDay, dueKm = dueKm)

    private fun epochDay(daysFromToday: Long) = today.plusDays(daysFromToday).toEpochDay()
}
