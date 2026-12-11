package com.carcarehelper.app.notifications

import android.content.Intent
import android.os.Bundle
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.core.wear.WearThreshold

/**
 * Marshals a [Reminder] through Intent extras or a [Bundle] (saved instance
 * state) so notification actions and the permission activity can carry the
 * full payload without persisted state.
 */
object ReminderExtras {
    private const val EXTRA_KEY = "com.carcarehelper.app.notifications.extra.REMINDER_KEY"
    private const val EXTRA_NAME = "com.carcarehelper.app.notifications.extra.REMINDER_NAME"
    private const val EXTRA_THRESHOLD = "com.carcarehelper.app.notifications.extra.REMINDER_THRESHOLD"
    private const val EXTRA_LEVEL = "com.carcarehelper.app.notifications.extra.REMINDER_LEVEL"
    private const val EXTRA_DUE_EPOCH_DAY = "com.carcarehelper.app.notifications.extra.REMINDER_DUE_EPOCH_DAY"
    private const val EXTRA_DUE_KM = "com.carcarehelper.app.notifications.extra.REMINDER_DUE_KM"
    private const val EXTRA_VEHICLE_NAME = "com.carcarehelper.app.notifications.extra.REMINDER_VEHICLE_NAME"
    private const val EXTRA_SUBJECT_KEY = "com.carcarehelper.app.notifications.extra.REMINDER_SUBJECT_KEY"
    private const val EXTRA_BASIS = "com.carcarehelper.app.notifications.extra.REMINDER_BASIS"

    fun put(
        intent: Intent,
        reminder: Reminder,
    ) {
        val bundle = Bundle()
        put(bundle, reminder)
        intent.putExtras(bundle)
    }

    fun get(intent: Intent): Reminder? = intent.extras?.let(::get)

    /** Packs the reminder the same way [put] packs an Intent, for saved instance state. */
    fun put(
        bundle: Bundle,
        reminder: Reminder,
    ) {
        bundle.putString(EXTRA_KEY, reminder.key)
        bundle.putString(EXTRA_NAME, reminder.name)
        bundle.putString(EXTRA_THRESHOLD, reminder.threshold?.name)
        bundle.putString(EXTRA_LEVEL, reminder.level)
        bundle.putString(EXTRA_VEHICLE_NAME, reminder.vehicleName)
        bundle.putString(EXTRA_SUBJECT_KEY, reminder.subjectKey)
        bundle.putString(EXTRA_BASIS, reminder.basis)
        reminder.dueAtEpochDay?.let { bundle.putLong(EXTRA_DUE_EPOCH_DAY, it) }
        reminder.dueAtKm?.let { bundle.putInt(EXTRA_DUE_KM, it) }
    }

    /** Inverse of [put] for Bundles; null when the bundle carries no reminder. */
    fun get(bundle: Bundle): Reminder? {
        val key = bundle.getString(EXTRA_KEY) ?: return null
        return Reminder(
            key = key,
            name = bundle.getString(EXTRA_NAME).orEmpty(),
            threshold = bundle.getString(EXTRA_THRESHOLD)?.let(WearThreshold::valueOf),
            level = bundle.getString(EXTRA_LEVEL),
            dueAtEpochDay =
                if (bundle.containsKey(EXTRA_DUE_EPOCH_DAY)) {
                    bundle.getLong(EXTRA_DUE_EPOCH_DAY)
                } else {
                    null
                },
            dueAtKm =
                if (bundle.containsKey(EXTRA_DUE_KM)) {
                    bundle.getInt(EXTRA_DUE_KM)
                } else {
                    null
                },
            vehicleName = bundle.getString(EXTRA_VEHICLE_NAME),
            subjectKey = bundle.getString(EXTRA_SUBJECT_KEY).orEmpty(),
            basis = bundle.getString(EXTRA_BASIS).orEmpty(),
        )
    }
}
