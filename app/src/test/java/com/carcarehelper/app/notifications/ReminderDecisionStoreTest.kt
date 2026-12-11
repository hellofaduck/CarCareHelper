package com.carcarehelper.app.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The rule behind «Убрать» and «Отложить…»: a decision silences its subject
 * while the reminder rests on the same basis; a dismissal lasts, a snooze
 * runs out on its day; a part installed anew or a policy with another end
 * date is a new matter. The SharedPreferences store keeps it all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderDecisionStoreTest {
    private val today: LocalDate = LocalDate.of(2026, 6, 15)
    private val store = SharedPrefsReminderDecisionStore(RuntimeEnvironment.getApplication())

    @Test
    fun dismissal_silencesEveryLevel_ofTheSameBasis() {
        store.dismiss("part:1", basis = "a")

        assertTrue(store.all().getValue("part:1").silences(basis = "a", today = today.plusYears(3)))
        assertFalse(store.all().getValue("part:1").silences(basis = "b", today = today))
    }

    @Test
    fun snooze_lastThroughItsDay_thenTheReminderReturns() {
        store.snooze("insurance:2", basis = "end", untilEpochDay = today.toEpochDay() + 10)

        val decision = store.all().getValue("insurance:2")
        assertFalse(decision.dismissed)
        assertTrue(decision.silences(basis = "end", today = today.plusDays(10)))
        assertFalse(decision.silences(basis = "end", today = today.plusDays(11)))
    }

    @Test
    fun aDecisionSurvivesTheProcess() {
        store.dismiss("part:1", basis = "a")
        store.snooze("part:2", basis = "b", untilEpochDay = 20_500)

        val reread = SharedPrefsReminderDecisionStore(RuntimeEnvironment.getApplication()).all()

        assertTrue(reread.getValue("part:1").dismissed)
        assertNull(reread.getValue("part:1").untilEpochDay)
        assertEquals(20_500L, reread.getValue("part:2").untilEpochDay)
        assertEquals("b", reread.getValue("part:2").basis)
    }

    @Test
    fun restore_forgetsTheDecision() {
        store.dismiss("part:1", basis = "a")

        store.restore("part:1")

        assertNull(store.all()["part:1"])
    }

    @Test
    fun forget_dropsEverySubjectGiven_andNothingElse() {
        store.dismiss("part:1", basis = "a")
        store.dismiss("part:2", basis = "a")
        store.dismiss("insurance:9", basis = "a")

        store.forget(listOf("part:1", "insurance:9"))

        assertEquals(setOf("part:2"), store.all().keys)
    }

    @Test
    fun aLaterDecisionReplacesTheEarlierOne() {
        store.dismiss("part:1", basis = "a")
        store.snooze("part:1", basis = "a", untilEpochDay = today.toEpochDay() + 3)

        val decision = store.all().getValue("part:1")
        assertFalse(decision.dismissed)
        assertEquals(today.toEpochDay() + 3, decision.untilEpochDay)
    }
}
