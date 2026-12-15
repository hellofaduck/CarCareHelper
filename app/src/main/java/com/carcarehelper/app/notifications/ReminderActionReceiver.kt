package com.carcarehelper.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.carcarehelper.app.core.reminders.Reminder
import java.time.Duration

/**
 * Handles notification action buttons. Private (exported=false in the
 * manifest) and driven exclusively by this app's PendingIntents, so no sender
 * authentication is required.
 */
class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        when (intent.action) {
            ACTION_ADD_TO_CALENDAR -> handleAddToCalendar(context, intent)
            ACTION_HIDE_REMINDER -> handleHide(context, intent)
            ACTION_SNOOZE_ODOMETER -> handleSnooze(context, intent)
        }
    }

    /**
     * Legacy-compat only: [ReminderNotifier] has shipped the «add to calendar»
     * action as an ACTIVITY PendingIntent ever since issue #9, so broadcasts
     * with this action reach the receiver solely from PendingIntents baked by
     * older app versions that survived an update. Keep it working (granted →
     * direct insert; missing → hand over to the permission activity), but do
     * not build new broadcast PendingIntents for it.
     */
    private fun handleAddToCalendar(
        context: Context,
        intent: Intent,
    ) {
        val reminder = ReminderExtras.get(intent) ?: return
        if (CalendarPermissions.hasWriteCalendarPermission(context)) {
            val result = CalendarEventWriter.insertEventResult(context, reminder)
            if (result is CalendarInsertResult.Success) {
                // Tracked like every insert, so the event dies together with
                // the reminder's source entity (issue #30).
                SharedPrefsCalendarEventLinkStore(context).put(reminder.key, result.eventId)
                markHandled(context, reminder)
            }
            // Success or failure — the outcome is surfaced. On failure nothing
            // is marked and no notification is cancelled: retry stays possible.
            CalendarInsertFeedback.show(context, result)
        } else {
            // Defer to the transparent permission activity, which completes
            // the insert (and marks the reminder handled) once granted. From a
            // broadcast this start is a background activity launch the system
            // may silently block on Android 14+ — one more reason the action
            // itself is now always an ACTIVITY PendingIntent.
            val activityIntent =
                Intent(context, ReminderPermissionActivity::class.java).apply {
                    action = ACTION_ADD_TO_CALENDAR
                    ReminderExtras.put(this, reminder)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(activityIntent)
        }
    }

    private fun handleHide(
        context: Context,
        intent: Intent,
    ) {
        val reminder = ReminderExtras.get(intent) ?: return
        markHandled(context, reminder)
    }

    private fun handleSnooze(
        context: Context,
        intent: Intent,
    ) {
        val days = intent.getIntExtra(EXTRA_SNOOZE_DAYS, 0)
        if (days <= 0) return
        val delay = Duration.ofDays(days.toLong())
        SharedPrefsShownReminderStore(context)
            .setOdometerNudgeNextCheckEpochMs(System.currentTimeMillis() + delay.toMillis())
        ReminderScheduler.scheduleOdometerNudgeCheckAfter(context, delay)
        ReminderNotifier.cancel(context, ReminderNotifier.ODOMETER_NUDGE_NOTIFICATION_ID)
    }

    private fun markHandled(
        context: Context,
        reminder: Reminder,
    ) {
        // The shown key carries the basis, same as the worker's dedup: hiding
        // silences THIS due cycle; a renewed/reinstalled/freshly-dated subject
        // reminds again (see [Reminder.shownKey]).
        SharedPrefsShownReminderStore(context).markShown(reminder.shownKey)
        ReminderNotifier.cancel(context, ReminderNotifier.reminderNotificationId(reminder))
    }

    companion object {
        const val ACTION_ADD_TO_CALENDAR = "com.carcarehelper.app.notifications.action.ADD_TO_CALENDAR"
        const val ACTION_HIDE_REMINDER = "com.carcarehelper.app.notifications.action.HIDE_REMINDER"
        const val ACTION_SNOOZE_ODOMETER = "com.carcarehelper.app.notifications.action.SNOOZE_ODOMETER"
        const val EXTRA_SNOOZE_DAYS = "com.carcarehelper.app.notifications.extra.SNOOZE_DAYS"
    }
}
