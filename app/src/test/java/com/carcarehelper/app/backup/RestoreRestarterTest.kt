package com.carcarehelper.app.backup

import android.app.AlarmManager
import android.content.ComponentName
import android.os.SystemClock
import com.carcarehelper.app.MainActivity
import com.carcarehelper.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * The terminal restore step: a successful restore must schedule exactly one
 * AlarmManager relaunch (~800 ms out, inexact `set` — no permission needed)
 * whose PendingIntent starts [MainActivity] explicitly — an alarm is the only
 * launch that works once the process is gone — and then kill the process.
 * Without a usable AlarmManager the exit still happens, but the toast honestly
 * asks for a manual reopen instead of promising a restart that will not occur.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RestoreRestarterTest {
    private val appContext = RuntimeEnvironment.getApplication()
    private val alarmManager = appContext.getSystemService(AlarmManager::class.java)

    @Before
    fun setUp() {
        ShadowToast.reset()
    }

    @Test
    fun exitAfterRestore_schedulesMainActivityAlarm_showsRestartToast_andExits() {
        var exits = 0
        val restarter = RestoreRestarter(appContext, exitProcess = { exits++ })
        val before = SystemClock.elapsedRealtime()

        restarter.exitAfterRestore()

        val after = SystemClock.elapsedRealtime()
        val alarm = shadowOf(alarmManager).scheduledAlarms.single()
        assertEquals(AlarmManager.ELAPSED_REALTIME, alarm.getType())
        assertTrue(
            "alarm must fire ~$RELAUNCH_DELAY_MILLIS ms after scheduling, was ${alarm.getTriggerAtMs()}",
            alarm.getTriggerAtMs() in (before + RELAUNCH_DELAY_MILLIS)..(after + RELAUNCH_DELAY_MILLIS),
        )
        // Fire the exact alarm the system would: its PendingIntent must open
        // THIS app — the whole point of the post-restore relaunch.
        shadowOf(alarmManager).fireAlarm(alarm)
        assertEquals(
            ComponentName(appContext, MainActivity::class.java),
            shadowOf(appContext).nextStartedActivity.component,
        )
        assertEquals(appContext.getString(R.string.backup_restore_restarting), ShadowToast.getTextOfLatestToast())
        assertEquals(1, exits)
    }

    @Test
    fun exitAfterRestore_twice_schedulesOnlyOneAlarm() {
        val restarter = RestoreRestarter(appContext, exitProcess = {})

        restarter.exitAfterRestore()
        restarter.exitAfterRestore()

        assertEquals(1, shadowOf(alarmManager).scheduledAlarms.size)
    }

    @Test
    fun exitAfterRestore_withoutAlarmManager_showsReopenToast_andStillExits() {
        var exits = 0
        val restarter = RestoreRestarter(appContext, alarmManager = null, exitProcess = { exits++ })

        restarter.exitAfterRestore()

        // No alarm can be scheduled — the toast must not promise a restart.
        assertEquals(0, shadowOf(alarmManager).scheduledAlarms.size)
        assertEquals(
            appContext.getString(R.string.backup_restore_reopen_manually),
            ShadowToast.getTextOfLatestToast(),
        )
        assertEquals(1, exits)
    }

    private companion object {
        const val RELAUNCH_DELAY_MILLIS = 800L
    }
}
