package com.carcarehelper.app.notifications

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Persistence for already-shown reminders and the odometer-nudge snooze gate.
 * An interface so tests (and future callers) can swap the backing store.
 */
interface ShownReminderStore {
    /** True when a notification for [key] has already been posted or handled. */
    fun isShown(key: String): Boolean

    /** Marks [key] as shown so subsequent checks skip it. */
    fun markShown(key: String)

    /** Every currently stored shown [key], prefix-stripped — the sweep reads this. */
    fun shownKeys(): Set<String>

    /**
     * Forgets [key]: the reminder behind it is no longer due (its data moved),
     * so the notification was cancelled and a fresh due cycle must notify.
     */
    fun clear(key: String)

    /** Epoch millis until which the odometer nudge must stay silent (snooze). */
    fun odometerNudgeNextCheckEpochMs(): Long

    fun setOdometerNudgeNextCheckEpochMs(epochMs: Long)
}

/**
 * SharedPreferences-backed [ShownReminderStore]. Survives process death and
 * reboots alongside WorkManager's own persisted work.
 */
class SharedPrefsShownReminderStore(
    context: Context,
) : ShownReminderStore {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun isShown(key: String): Boolean = prefs.getBoolean(shownKey(key), false)

    override fun markShown(key: String) {
        // Reminder keys accumulate forever (escalation creates new keys); past a
        // sane cap, forget them all — reminders may re-notify once, which beats
        // unbounded prefs growth over years of use.
        if (prefs.all.size > MAX_STORED_KEYS) {
            prefs.edit { clear() }
        }
        prefs.edit { putBoolean(shownKey(key), true) }
    }

    override fun shownKeys(): Set<String> =
        prefs.all.keys
            .filter { it.startsWith(SHOWN_PREFIX) }
            .mapTo(mutableSetOf()) { it.removePrefix(SHOWN_PREFIX) }

    override fun clear(key: String) {
        prefs.edit { remove(shownKey(key)) }
    }

    override fun odometerNudgeNextCheckEpochMs(): Long = prefs.getLong(KEY_NUDGE_GATE, 0L)

    override fun setOdometerNudgeNextCheckEpochMs(epochMs: Long) {
        prefs.edit { putLong(KEY_NUDGE_GATE, epochMs) }
    }

    private fun shownKey(key: String) = "$SHOWN_PREFIX$key"

    private companion object {
        private const val MAX_STORED_KEYS = 300
        const val PREFS_NAME = "notifications_shown_reminders"
        const val KEY_NUDGE_GATE = "odometer_nudge_next_check_epoch_ms"
        const val SHOWN_PREFIX = "shown_"
    }
}
