package com.carcarehelper.app.backup

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.Toast
import com.carcarehelper.app.MainActivity
import com.carcarehelper.app.R
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The terminal step of a successful restore (see [BackupRestorer]): the
 * database file was swapped in, but every repository created before the swap
 * still holds DAOs of the closed Room instance — the process MUST die.
 *
 * The «restart» itself cannot be a `startActivity`: there is no live process
 * left to launch one from, and starting activities from the background is
 * silently blocked on Android 10+. Instead [exitAfterRestore] schedules an
 * [AlarmManager] relaunch (~800 ms out, plain inexact `set` — no permission,
 * no notification) whose PendingIntent starts [MainActivity] explicitly after
 * the process is gone, then kills the process with `Runtime.exit(0)`, exactly
 * as before. When AlarmManager is unavailable or refuses the set, the exit
 * still happens, but the toast honestly asks the user to reopen the app
 * themselves instead of promising a restart that will not occur.
 *
 * The restore completes BEFORE this class is ever touched: the ViewModel emits
 * [com.carcarehelper.app.ui.settings.RestoreUiEvent.Restored] only after
 * `performRestore` returned successfully, and the screen collector runs on the
 * next frame — so the exit can never interrupt the swap.
 */
class RestoreRestarter(
    private val context: Context,
    /** Null forces the honest-exit fallback (tests; a device without an AM). */
    private val alarmManager: AlarmManager? = context.getSystemService(AlarmManager::class.java),
    /** Overridden by tests: the production hook kills the process. */
    private val exitProcess: () -> Unit = { Runtime.getRuntime().exit(0) },
) {
    private val scheduled = AtomicBoolean(false)

    /**
     * True when the app will relaunch automatically (alarm scheduled now, or
     * already scheduled by an earlier call). Double-taps land here a second
     * time only if a future regression re-emits the restored event; the flag
     * keeps a second alarm from stacking on top of the first.
     */
    fun scheduleRelaunch(): Boolean {
        val alarmManager = this.alarmManager ?: return false
        return if (scheduled.compareAndSet(false, true)) {
            try {
                alarmManager.set(
                    AlarmManager.ELAPSED_REALTIME,
                    SystemClock.elapsedRealtime() + RELAUNCH_DELAY_MILLIS,
                    relaunchPendingIntent(),
                )
                true
            } catch (ignored: Exception) {
                // The alarm is not actually set — let the caller report the
                // honest fallback and leave the flag matching reality.
                scheduled.set(false)
                false
            }
        } else {
            true
        }
    }

    /**
     * Schedules the relaunch, shows the matching toast (restart promise or
     * honest fallback) and kills the process. The toast is system-rendered on
     * this targetSdk, so it survives the exit just like the pre-fix toast did.
     */
    fun exitAfterRestore() {
        val messageRes =
            if (scheduleRelaunch()) {
                R.string.backup_restore_restarting
            } else {
                R.string.backup_restore_reopen_manually
            }
        Toast.makeText(context, messageRes, Toast.LENGTH_LONG).show()
        exitProcess()
    }

    /**
     * Explicit component intent: the alarm fires from the system's own
     * process, so only an explicit `Intent(context, MainActivity)` is
     * guaranteed to open THIS app. FLAG_IMMUTABLE is mandatory from 31;
     * FLAG_UPDATE_CURRENT with the fixed request code makes an identical
     * re-schedule replace (not duplicate) the alarm.
     */
    private fun relaunchPendingIntent(): PendingIntent =
        PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private companion object {
        /** Long enough for the process to fully die, short enough to feel instant. */
        const val RELAUNCH_DELAY_MILLIS = 800L
        const val REQUEST_CODE = 1_002_001
    }
}
