package com.carcarehelper.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.carcarehelper.app.MainActivity
import com.carcarehelper.app.R
import com.carcarehelper.app.core.reminders.Reminder

/**
 * Builds and posts reminder notifications on the single "reminders" channel.
 * Posting methods return false (and do nothing) when POST_NOTIFICATIONS is
 * not granted — the caller decides whether to mark the key as shown.
 */
object ReminderNotifier {
    const val CHANNEL_ID = "reminders"

    /** Fixed id for the odometer nudge (one at a time). */
    const val ODOMETER_NUDGE_NOTIFICATION_ID = 90_001

    /** Stable per-reminder id: the same reminder replaces its own notification. */
    fun reminderNotificationId(reminder: Reminder): Int = reminder.key.hashCode()

    fun postReminder(
        context: Context,
        reminder: Reminder,
    ): Boolean {
        // Canonical inline guard so Android Lint sees the permission check
        // (POST_NOTIFICATIONS is runtime-only from API 33).
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val id = reminderNotificationId(reminder)
        val title = ReminderTexts.title(context, reminder)
        val text = ReminderTexts.text(context, reminder)
        val builder = baseBuilder(context, title, text)
        // A to-do is not a meeting: its notification carries no «В календарь»
        // action (issue #31) — the hide action stays for every reminder.
        if (!reminder.subjectKey.startsWith(TODO_SUBJECT_PREFIX)) {
            builder.addAction(
                0,
                context.getString(R.string.action_add_to_calendar),
                calendarActionPendingIntent(context, id, reminder),
            )
        }
        val notification =
            builder
                .addAction(
                    0,
                    context.getString(R.string.action_hide),
                    actionPendingIntent(context, ReminderActionReceiver.ACTION_HIDE_REMINDER, id, reminder),
                ).build()
        NotificationManagerCompat.from(context).notify(id, notification)
        return true
    }

    /** Odometer nudge for one car; the title names it. */
    fun postOdometerNudge(
        context: Context,
        daysSinceLastEntry: Int,
        vehicleName: String,
    ): Boolean {
        val text =
            context.resources.getQuantityString(
                R.plurals.odometer_nudge_text,
                daysSinceLastEntry,
                daysSinceLastEntry,
            )
        val title =
            context.getString(
                R.string.notification_title_with_vehicle,
                vehicleName,
                context.getString(R.string.odometer_nudge_title),
            )
        return postNudge(context, title, text)
    }

    /** Odometer nudge for several cars at once: one notification listing them. */
    fun postOdometerNudgeForVehicles(
        context: Context,
        vehicleNames: List<String>,
    ): Boolean =
        postNudge(
            context,
            title = context.getString(R.string.odometer_nudge_title),
            text = context.getString(R.string.odometer_nudge_text_many, vehicleNames.joinToString(", ")),
        )

    private fun postNudge(
        context: Context,
        title: String,
        text: String,
    ): Boolean {
        // Same canonical inline guard as in postReminder, for Android Lint.
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val notification =
            baseBuilder(context, title, text)
                .addAction(
                    0,
                    context.getString(R.string.action_snooze_one_day),
                    snoozePendingIntent(context, SNOOZE_ONE_DAY),
                ).addAction(
                    0,
                    context.getString(R.string.action_snooze_one_week),
                    snoozePendingIntent(context, SNOOZE_ONE_WEEK),
                ).addAction(
                    0,
                    context.getString(R.string.action_snooze_one_month),
                    snoozePendingIntent(context, SNOOZE_ONE_MONTH),
                ).build()
        NotificationManagerCompat.from(context).notify(ODOMETER_NUDGE_NOTIFICATION_ID, notification)
        return true
    }

    fun cancel(
        context: Context,
        notificationId: Int,
    ) {
        NotificationManagerCompat.from(context).cancel(notificationId)
    }

    /** Makes sure the channel exists, then starts the builder every notification shares. */
    private fun baseBuilder(
        context: Context,
        title: String,
        text: String,
    ): NotificationCompat.Builder {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notifications_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
        return NotificationCompat
            .Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java),
                    PENDING_FLAGS,
                ),
            ).setAutoCancel(true)
    }

    private fun actionPendingIntent(
        context: Context,
        action: String,
        requestCode: Int,
        reminder: Reminder,
    ): PendingIntent {
        val intent =
            Intent(context, ReminderActionReceiver::class.java).apply {
                this.action = action
                ReminderExtras.put(this, reminder)
            }
        return PendingIntent.getBroadcast(context, requestCode, intent, PENDING_FLAGS)
    }

    /**
     * The «add to calendar» action is ALWAYS an ACTIVITY PendingIntent landing
     * in [ReminderPermissionActivity], which branches on the permission state
     * at TAP time: granted → insert immediately and finish (no UI beyond the
     * feedback toast), missing → permission flow. Baking a broadcast here and
     * deferring the decision to posting time went stale in both directions
     * (issue #9): without the permission the receiver had to start the
     * activity itself — a background activity launch the system silently
     * blocks on Android 14+ — and with the permission later revoked the same
     * blocked start meant a tap that did nothing at all. An ACTIVITY
     * PendingIntent tapped by the user is a foreground launch and always
     * allowed.
     */
    private fun calendarActionPendingIntent(
        context: Context,
        requestCode: Int,
        reminder: Reminder,
    ): PendingIntent {
        val intent =
            Intent(context, ReminderPermissionActivity::class.java).apply {
                action = ReminderActionReceiver.ACTION_ADD_TO_CALENDAR
                ReminderExtras.put(this, reminder)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        return PendingIntent.getActivity(context, requestCode, intent, PENDING_FLAGS)
    }

    private fun snoozePendingIntent(
        context: Context,
        days: Int,
    ): PendingIntent {
        val intent =
            Intent(context, ReminderActionReceiver::class.java).apply {
                action = ReminderActionReceiver.ACTION_SNOOZE_ODOMETER
                putExtra(ReminderActionReceiver.EXTRA_SNOOZE_DAYS, days)
            }
        // Extras are NOT part of PendingIntent identity, so all three snooze
        // lengths must differ by requestCode — with one shared code
        // FLAG_UPDATE_CURRENT would collapse them into the last one's extras.
        return PendingIntent.getBroadcast(context, ODOMETER_NUDGE_NOTIFICATION_ID + days, intent, PENDING_FLAGS)
    }

    private const val PENDING_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    private const val SNOOZE_ONE_DAY = 1
    private const val SNOOZE_ONE_WEEK = 7
    private const val SNOOZE_ONE_MONTH = 30

    /** Personal to-do reminders (see [ReminderTexts] for the wording). */
    private const val TODO_SUBJECT_PREFIX = "todo:"
}
