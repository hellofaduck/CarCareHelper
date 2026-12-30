package com.carcarehelper.app.notifications

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * Enqueues the reminder-check work. Periodic work uses WorkManager's own
 * persistence (survives reboot via its system broadcast), so no boot receiver
 * or extra permission is needed here.
 */
object ReminderScheduler {
    private const val PERIODIC_WORK_NAME = "reminder-check-periodic"
    private const val SNOOZE_WORK_NAME = "odometer-nudge-snoozed-check"
    const val CHECK_NOW_WORK_NAME = "reminder-check-now"
    private const val CHECK_INTERVAL_HOURS = 12L
    private const val TODO_LEAD_WORK_NAME_PREFIX = "todo-lead-check-"

    /** Periodic check every ~12h; UPDATE keeps the name while re-enqueuing. */
    fun schedulePeriodicChecks(context: Context) {
        val request =
            PeriodicWorkRequestBuilder<ReminderCheckWorker>(CHECK_INTERVAL_HOURS, TimeUnit.HOURS)
                .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    /**
     * One-off check after a snooze delay, so the odometer nudge comes back
     * even without waiting for the next periodic tick. REPLACE extends an
     * earlier snooze if the user snoozes again.
     */
    fun scheduleOdometerNudgeCheckAfter(
        context: Context,
        delay: Duration,
    ) {
        val request =
            OneTimeWorkRequestBuilder<ReminderCheckWorker>()
                .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
                .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            SNOOZE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /**
     * One-off check right away — used when the user grants notifications, so
     * everything already due is delivered instead of waiting for the next
     * periodic tick (up to 12 h away). KEEP reuses a queued check instead of
     * adding a second one.
     */
    fun scheduleCheckNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<ReminderCheckWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            CHECK_NOW_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    /**
     * One-off check after reminder-relevant data changed (a save, a delete, an
     * import — see [ReminderCoordinator]). Shares the unique name with
     * [scheduleCheckNow]: there is never more than one pending check, and
     * REPLACE coalesces a burst of writes (an import commits many rows one by
     * one) into a single check that runs when the last emission lands. A check
     * already RUNNING is cancelled and restarted — the worker is idempotent,
     * so at worst a duplicate notification replaces itself under the same id.
     */
    fun scheduleDataChangeCheck(context: Context) {
        val request = OneTimeWorkRequestBuilder<ReminderCheckWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            CHECK_NOW_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /** The unique-work name of one to-do's precision lead check. */
    private fun todoLeadWorkName(todoId: Long) = TODO_LEAD_WORK_NAME_PREFIX + todoId

    /**
     * One-off check right before a to-do's reminder moment (its due-day
     * midnight minus the lead — see [ReminderCoordinator]): "remind 12 hours
     * before" must not drift a whole half-day behind the ~12 h periodic tick.
     * Each to-do owns its unique name, and REPLACE re-arms it when the row is
     * edited — so editing a task's date or lead moves its wake.
     */
    fun scheduleTodoLeadCheckAfter(
        context: Context,
        todoId: Long,
        delay: Duration,
    ) {
        val request =
            OneTimeWorkRequestBuilder<ReminderCheckWorker>()
                .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
                .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            todoLeadWorkName(todoId),
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /** Drops a to-do's pending lead check (no lead, no due date, or past-due). */
    fun cancelTodoLeadCheck(
        context: Context,
        todoId: Long,
    ) {
        WorkManager.getInstance(context).cancelUniqueWork(todoLeadWorkName(todoId))
    }
}
