package com.carcarehelper.app.settings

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
 * The two ways the «Пора менять масло» card can be put off: the dismissed due
 * window («Скрыть») and the snooze-until epoch day («Отложить до…»), plus the
 * visibility rule between them — snoozed through the chosen day, back the day
 * after it; the window dismissal outlives the snooze.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OilProposalDismissalStoreTest {
    private val windowKey = "${LocalDate.of(2026, 6, 29).toEpochDay()}|${130_000 + 10_000}"
    private val snoozeDay = LocalDate.of(2026, 6, 10).toEpochDay()
    private val today = LocalDate.of(2026, 6, 5).toEpochDay()

    /** The visibility rule with the positional defaults the tests lean on. */
    private fun hidden(
        dismissedWindowKey: String?,
        snoozeUntilEpochDay: Long? = null,
        proposalWindowKey: String = windowKey,
        todayEpochDay: Long = today,
    ): Boolean =
        isOilProposalHidden(
            dismissedWindowKey = dismissedWindowKey,
            snoozeUntilEpochDay = snoozeUntilEpochDay,
            proposalWindowKey = proposalWindowKey,
            todayEpochDay = todayEpochDay,
        )

    @Test
    fun inMemoryStore_snooze_survivesInTheFlow_andKeepsDismissalsSeparate() {
        val store = InMemoryOilProposalDismissalStore()

        store.snoozeUntil(vehicleId = 1, untilEpochDay = snoozeDay)
        store.dismiss(vehicleId = 2, windowKey = windowKey)

        assertEquals(mapOf(1L to snoozeDay), store.snoozeUntilDays.value)
        assertEquals(mapOf(2L to windowKey), store.dismissedWindows.value)
    }

    @Test
    fun snooze_hidesThroughTheChosenDay_inclusive_andReturnsTheDayAfter() {
        val dayBefore = LocalDate.of(2026, 6, 9).toEpochDay()
        val dayAfter = LocalDate.of(2026, 6, 11).toEpochDay()

        assertTrue(hidden(dismissedWindowKey = null, snoozeUntilEpochDay = snoozeDay, todayEpochDay = dayBefore))
        // The chosen day itself is still quiet — the card returns strictly AFTER the date.
        assertTrue(hidden(dismissedWindowKey = null, snoozeUntilEpochDay = snoozeDay, todayEpochDay = snoozeDay))
        assertFalse(hidden(dismissedWindowKey = null, snoozeUntilEpochDay = snoozeDay, todayEpochDay = dayAfter))
    }

    @Test
    fun windowDismissal_hidesItsOwnWindow_only() {
        val otherWindow = "${LocalDate.of(2026, 7, 13).toEpochDay()}|"

        assertTrue(hidden(dismissedWindowKey = windowKey))
        assertFalse(hidden(dismissedWindowKey = windowKey, proposalWindowKey = otherWindow))
        assertFalse(hidden(dismissedWindowKey = null))
    }

    @Test
    fun snooze_wins_overWindowChanges_untilTheDatePasses() {
        // The due window changed meanwhile (the dismissal names the old key),
        // yet the chosen date keeps the card quiet — it returns the day after.
        val otherWindow = "${LocalDate.of(2026, 7, 13).toEpochDay()}|"
        val dayAfter = LocalDate.of(2026, 6, 11).toEpochDay()

        assertTrue(
            hidden(
                dismissedWindowKey = windowKey,
                snoozeUntilEpochDay = snoozeDay,
                proposalWindowKey = otherWindow,
            ),
        )
        assertFalse(
            hidden(
                dismissedWindowKey = windowKey,
                snoozeUntilEpochDay = snoozeDay,
                proposalWindowKey = otherWindow,
                todayEpochDay = dayAfter,
            ),
        )
    }

    @Test
    fun expiredSnooze_fallsBackToTheWindowRule() {
        // Snoozed through June 10 AND the current window dismissed: the window
        // keeps the card quiet after the snooze has expired.
        val dayAfter = LocalDate.of(2026, 6, 11).toEpochDay()

        assertTrue(
            hidden(
                dismissedWindowKey = windowKey,
                snoozeUntilEpochDay = snoozeDay,
                todayEpochDay = dayAfter,
            ),
        )
    }

    @Test
    fun sharedPrefsStore_snoozeKeysStayOutOfTheWindowMap_andSurviveRecreation() {
        val context = RuntimeEnvironment.getApplication()
        val store = SharedPrefsOilProposalDismissalStore(context)

        store.dismiss(vehicleId = 5, windowKey = windowKey)
        store.snoozeUntil(vehicleId = 5, untilEpochDay = snoozeDay)
        store.snoozeUntil(vehicleId = 7, untilEpochDay = snoozeDay + 1)

        // Same car in both maps; a fresh instance reads both back from prefs.
        val reloaded = SharedPrefsOilProposalDismissalStore(context)
        assertEquals(windowKey, reloaded.dismissedWindows.value[5L])
        assertEquals(snoozeDay, reloaded.snoozeUntilDays.value[5L])
        assertEquals(snoozeDay + 1, reloaded.snoozeUntilDays.value[7L])
        assertNull(reloaded.dismissedWindows.value[7L])
    }
}
