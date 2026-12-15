package com.carcarehelper.app.notifications

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.carcarehelper.app.R
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.time.LocalDate

/**
 * Transparent helper activity launched from a notification's "add to
 * calendar" action when the calendar permissions are missing. Requests BOTH
 * of them (READ_CALENDAR and WRITE_CALENDAR) in one system request — finding
 * a writable calendar needs read, inserting the event needs write — with
 * rationale first, and completes the pending insert. Private and excluded
 * from recents; shows no UI of its own beyond system dialogs.
 *
 * An OVERDUE reminder (its due day is in the past) first asks which day the
 * event should carry ([CalendarRescheduleDialog], prefilled with today):
 * cancelling inserts nothing and keeps the notification retryable.
 *
 * The pending reminder survives recreation (the system permission dialog can
 * destroy this activity underneath itself): it is re-packed into saved
 * instance state exactly the way [ReminderExtras] packs it into an Intent.
 * [insertCompleted] is persisted too — after a recreation-with-grant the
 * activity result registry re-delivers the granted result in onStart, and
 * without the guard onCreate and the callback would each insert an event.
 */
class ReminderPermissionActivity : ComponentActivity() {
    private var pendingReminder: Reminder? = null
    private var insertCompleted = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            val reminder = pendingReminder
            when {
                grants.allCalendarPermissionsGranted() && reminder != null -> startInsertFlow(reminder)
                // Result delivered before the reminder was (re)stored: the
                // action payload is gone and nothing was inserted — say so.
                grants.allCalendarPermissionsGranted() -> {
                    failWith(R.string.calendar_insert_error_stale)
                    finish()
                }
                // Neither dialog would return: the user chose "don't ask
                // again" (or denied with the system toggle) — the only way
                // forward is the app's settings page.
                !canShowRequestRationale() -> {
                    openAppSettings()
                    finish()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        insertCompleted =
            savedInstanceState?.getBoolean(STATE_INSERT_COMPLETED, false) ?: false
        val reminder =
            savedInstanceState?.let { ReminderExtras.get(it) } ?: ReminderExtras.get(intent)
        if (reminder == null) {
            // No payload anywhere: the launch is stale (extras lost in an OEM
            // recreation edge case, or a hand-fired intent). Never leave the
            // user with a tap that silently does nothing — and keep the
            // notification so the action stays retryable.
            failWith(R.string.calendar_insert_error_stale)
            finish()
            return
        }
        pendingReminder = reminder
        if (CalendarPermissions.hasWriteCalendarPermission(this)) {
            startInsertFlow(reminder)
            return
        }
        if (canShowRequestRationale()) {
            showRationale()
        } else {
            permissionLauncher.launch(CALENDAR_PERMISSIONS)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingReminder?.let { ReminderExtras.put(outState, it) }
        outState.putBoolean(STATE_INSERT_COMPLETED, insertCompleted)
    }

    private fun canShowRequestRationale(): Boolean =
        CALENDAR_PERMISSIONS.any { shouldShowRequestPermissionRationale(it) }

    private fun Map<String, Boolean>.allCalendarPermissionsGranted(): Boolean =
        CALENDAR_PERMISSIONS.all { this[it] == true }

    private fun showRationale() {
        // Explicit dialog theme: this activity itself is translucent.
        AlertDialog
            .Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.calendar_permission_rationale_title)
            .setMessage(R.string.calendar_permission_rationale_text)
            .setPositiveButton(R.string.action_continue) { _, _ ->
                permissionLauncher.launch(CALENDAR_PERMISSIONS)
            }.setNegativeButton(R.string.action_cancel) { _, _ -> finish() }
            .show()
    }

    private fun completeInsert(reminder: Reminder) {
        if (insertCompleted) return
        insertCompleted = true
        val result = CalendarEventWriter.insertEventResult(this, reminder)
        if (result is CalendarInsertResult.Success) {
            // The event id is tracked so the event dies together with the
            // reminder's source entity (issue #30).
            SharedPrefsCalendarEventLinkStore(this).put(reminder.key, result.eventId)
            SharedPrefsShownReminderStore(this).markShown(reminder.shownKey)
            ReminderNotifier.cancel(this, ReminderNotifier.reminderNotificationId(reminder))
        }
        CalendarInsertFeedback.show(this, result)
    }

    /**
     * Permissions are in place: not-overdue reminders insert straight away,
     * overdue ones first ask which day the event should carry. Nothing runs
     * until the picker is confirmed — recreation while it is up re-opens it
     * from the restored [pendingReminder], and [completeInsert]'s once-guard
     * keeps a confirmed insert from running twice.
     */
    private fun startInsertFlow(reminder: Reminder) {
        when (val step = calendarInsertStepOf(reminder, LocalDate.now().toEpochDay())) {
            is CalendarInsertStep.Direct -> {
                completeInsert(step.reminder)
                finish()
            }
            is CalendarInsertStep.Reschedule -> showRescheduleDialog(step.reminder)
        }
    }

    private fun showRescheduleDialog(reminder: Reminder) {
        setContent {
            CarCareHelperTheme {
                CalendarRescheduleDialog(
                    onDismiss = { finish() },
                    onConfirm = { chosenDay ->
                        // The event lands on the CHOSEN day; the reminder's
                        // key/basis (and with them shown-dedup) stay untouched.
                        completeInsert(reminder.copy(dueAtEpochDay = chosenDay))
                        finish()
                    },
                )
            }
        }
    }

    private fun failWith(messageRes: Int) {
        Toast.makeText(this, messageRes, Toast.LENGTH_LONG).show()
    }

    private fun openAppSettings() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            },
        )
    }

    private companion object {
        val CALENDAR_PERMISSIONS =
            arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        const val STATE_INSERT_COMPLETED =
            "com.carcarehelper.app.notifications.state.INSERT_COMPLETED"
    }
}
