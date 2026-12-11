package com.carcarehelper.app.notifications

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.provider.CalendarContract
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.carcarehelper.app.R
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.core.wear.WearThreshold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * End-to-end tests of the reminder notification's action BUTTONS: the posted
 * notification's real PendingIntents are fired with [android.app.PendingIntent.send],
 * not a hand-built receiver intent, so the exact wiring behind a user's tap is
 * what gets verified. «В календарь» on an overdue km-only part (no due date —
 * the writer must fall back to a timed event today) inserts via the receiver
 * when both calendar permissions are granted, and opens [ReminderPermissionActivity]
 * directly when either is missing (an activity start made from the receiver is a
 * background launch the system may silently block). The odometer nudge's
 * snooze buttons each carry their own delay.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderCalendarActionTest {
    private lateinit var appContext: Application
    private lateinit var notificationManager: NotificationManager
    private lateinit var store: SharedPrefsShownReminderStore
    private lateinit var provider: FakeCalendarProvider

    private val overduePartReminder =
        Reminder(
            key = "part:1:OVERDUE",
            name = "Brake pads",
            threshold = WearThreshold.OVERDUE,
            level = null,
            dueAtEpochDay = null,
            dueAtKm = 110_000,
            vehicleName = "Volga Sigma",
        )

    @Before
    fun setUp() {
        appContext = RuntimeEnvironment.getApplication()
        shadowOf(appContext).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notificationManager = appContext.getSystemService(NotificationManager::class.java)
        store = SharedPrefsShownReminderStore(appContext)
        provider = FakeCalendarProvider()
        provider.calendarsCursor = singleCalendarCursor()
        provider.register()
    }

    @Test
    fun calendarActionWithPermission_firesReceiver_insertsAndCancels() {
        grantCalendarPermissions()
        ReminderNotifier.postReminder(appContext, overduePartReminder)

        // The exact intent the notification's PendingIntent captured is what
        // the receiver is invoked with (Robolectric does not dispatch
        // broadcast PendingIntents through send()).
        val captured = shadowOf(calendarAction().actionIntent).savedIntent
        assertEquals(ComponentName(appContext, ReminderActionReceiver::class.java), captured.component)
        assertEquals(
            ReminderActionReceiver.ACTION_ADD_TO_CALENDAR,
            captured.action,
        )
        ReminderActionReceiver().onReceive(appContext, captured)

        val values = provider.insertedValues.single()
        assertEquals("Volga Sigma · Brake pads: replacement", values.getAsString(CalendarContract.Events.TITLE))
        assertTrue(store.isShown(overduePartReminder.shownKey))
        assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
    }

    @Test
    fun calendarActionWithoutPermission_opensPermissionActivityWithPayload() {
        // Either missing permission routes the tap to the activity; denying
        // both is the state a fresh install is in before any grant.
        shadowOf(appContext).denyPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
        ReminderNotifier.postReminder(appContext, overduePartReminder)

        calendarAction().actionIntent.send(appContext, 0, null)

        assertTrue(provider.insertedValues.isEmpty())
        val started = shadowOf(appContext).nextStartedActivity
        assertNotNull(started)
        assertEquals(ComponentName(appContext, ReminderPermissionActivity::class.java), started.component)
        assertEquals(overduePartReminder, ReminderExtras.get(started))
    }

    @Test
    fun snoozeButtons_eachCarriesItsOwnDelay() {
        if (!WorkManager.isInitialized()) {
            WorkManagerTestInitHelper.initializeTestWorkManager(appContext)
        }
        ReminderNotifier.postOdometerNudge(appContext, daysSinceLastEntry = 25, vehicleName = "Daily")
        val pendingIntents =
            shadowOf(notificationManager)
                .allNotifications
                .single()
                .actions
                .map { shadowOf(it.actionIntent).savedIntent }

        // Extras are not part of PendingIntent identity: with one shared
        // requestCode the three buttons used to collapse into the month extras.
        assertEquals(
            listOf(SNOOZE_ONE_DAY, SNOOZE_ONE_WEEK, SNOOZE_ONE_MONTH),
            pendingIntents.map { it.getIntExtra(ReminderActionReceiver.EXTRA_SNOOZE_DAYS, 0) },
        )

        // Firing the FIRST button ("1 day") snoozes by a day, not a month.
        ReminderActionReceiver().onReceive(appContext, pendingIntents.first())
        val gate = store.odometerNudgeNextCheckEpochMs()
        assertTrue("gate must be ahead: $gate", gate > System.currentTimeMillis())
        assertTrue(
            "gate must be ~one day ahead, was a month: $gate",
            gate <= System.currentTimeMillis() + TWO_DAYS_MILLIS,
        )
    }

    private fun grantCalendarPermissions() {
        shadowOf(appContext).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
    }

    /** The «add to calendar» action of the freshly posted reminder notification. */
    private fun calendarAction(): Notification.Action =
        shadowOf(notificationManager)
            .allNotifications
            .single()
            .actions
            .first { it.title == appContext.getString(R.string.action_add_to_calendar) }

    private companion object {
        const val SNOOZE_ONE_DAY = 1
        const val SNOOZE_ONE_WEEK = 7
        const val SNOOZE_ONE_MONTH = 30
        const val TWO_DAYS_MILLIS = 2L * 24 * 60 * 60 * 1000
    }
}
