package com.carcarehelper.app.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests of the updater's cadence and availability policy. */
class UpdatePolicyTest {
    @Test
    fun neverChecked_isDueImmediately() {
        assertTrue(UpdatePolicy.isCheckDue(lastCheckEpochMillis = null, nowEpochMillis = 1_000L))
    }

    @Test
    fun checkedJustNow_isNotDue() {
        assertTrue(!UpdatePolicy.isCheckDue(lastCheckEpochMillis = 1_000L, nowEpochMillis = 1_000L + 60_000L))
    }

    @Test
    fun checkedMoreThanADayAgo_isDue() {
        val last = 1_000L
        val now = last + UpdatePolicy.CHECK_INTERVAL_MILLIS
        assertTrue(UpdatePolicy.isCheckDue(lastCheckEpochMillis = last, nowEpochMillis = now))
    }

    @Test
    fun checkedLessThanADayAgo_isNotDue() {
        val last = 1_000L
        assertFalse(
            UpdatePolicy.isCheckDue(
                lastCheckEpochMillis = last,
                nowEpochMillis = last + UpdatePolicy.CHECK_INTERVAL_MILLIS - 1,
            ),
        )
    }

    @Test
    fun isNewer_strictlyGreaterOnly() {
        assertTrue(UpdatePolicy.isNewer(releaseVersionCode = 2, installedVersionCode = 1))
        assertFalse(UpdatePolicy.isNewer(releaseVersionCode = 1, installedVersionCode = 1))
        assertFalse(UpdatePolicy.isNewer(releaseVersionCode = 1, installedVersionCode = 2))
    }

    @Test
    fun startupCheck_autoUpdateDisabled_skippedEvenWhenDue() {
        val last = 1_000L
        val now = last + UpdatePolicy.CHECK_INTERVAL_MILLIS
        assertFalse(
            UpdatePolicy.isStartupCheckDue(
                autoUpdateEnabled = false,
                lastCheckEpochMillis = last,
                nowEpochMillis = now,
            ),
        )
    }

    @Test
    fun startupCheck_autoUpdateDisabled_neverChecked_stillSkipped() {
        assertFalse(
            UpdatePolicy.isStartupCheckDue(
                autoUpdateEnabled = false,
                lastCheckEpochMillis = null,
                nowEpochMillis = 1_000L,
            ),
        )
    }

    @Test
    fun startupCheck_enabledAndDue_runs() {
        val last = 1_000L
        val now = last + UpdatePolicy.CHECK_INTERVAL_MILLIS
        assertTrue(
            UpdatePolicy.isStartupCheckDue(
                autoUpdateEnabled = true,
                lastCheckEpochMillis = last,
                nowEpochMillis = now,
            ),
        )
    }

    @Test
    fun startupCheck_enabledButCheckedLessThanADayAgo_skipped() {
        val last = 1_000L
        assertFalse(
            UpdatePolicy.isStartupCheckDue(
                autoUpdateEnabled = true,
                lastCheckEpochMillis = last,
                nowEpochMillis = last + UpdatePolicy.CHECK_INTERVAL_MILLIS - 1,
            ),
        )
    }
}
