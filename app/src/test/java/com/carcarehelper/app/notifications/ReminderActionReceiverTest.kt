package com.carcarehelper.app.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.provider.CalendarContract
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
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderActionReceiverTest {
    private lateinit var appContext: Application
    private lateinit var notificationManager: NotificationManager
    private lateinit var store: SharedPrefsShownReminderStore
    private lateinit var provider: FakeCalendarProvider

    private val partReminder =
        Reminder(
            key = "part:1:APPROACHING",
            name = "Engine oil",
            threshold = WearThreshold.APPROACHING,
            level = null,
            dueAtEpochDay = null,
            dueAtKm = 110_000,
        )

    @Before
    fun setUp() {
        appContext = RuntimeEnvironment.getApplication()
        notificationManager = appContext.getSystemService(NotificationManager::class.java)
        store = SharedPrefsShownReminderStore(appContext)
        provider = FakeCalendarProvider()
        provider.calendarsCursor = singleCalendarCursor()
        provider.register()
    }

    @Test
    fun addToCalendarInsertsEventMarksShownAndCancelsNotification() {
        grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
        ReminderNotifier.postReminder(appContext, partReminder)
        assertEquals(1, shadowOf(notificationManager).allNotifications.size)
        assertTrue(!store.isShown(partReminder.shownKey))

        onReceiveWithAction(ReminderActionReceiver.ACTION_ADD_TO_CALENDAR, partReminder)

        val values = provider.insertedValues.single()
        assertEquals("Engine oil: replacement", values.getAsString(CalendarContract.Events.TITLE))
        assertEquals(5L, values.getAsLong(CalendarContract.Events.CALENDAR_ID))
        assertTrue(store.isShown(partReminder.shownKey))
        assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
        assertEquals(
            appContext.getString(R.string.calendar_insert_success),
            ShadowToast.getTextOfLatestToast(),
        )
    }

    @Test
    fun addToCalendarWithoutWritableCalendarShowsFailureAndKeepsNotification() {
        grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
        provider.calendarsCursor = null
        ReminderNotifier.postReminder(appContext, partReminder)
        assertEquals(1, shadowOf(notificationManager).allNotifications.size)

        onReceiveWithAction(ReminderActionReceiver.ACTION_ADD_TO_CALENDAR, partReminder)

        // Nothing inserted, notification kept for retry, reason surfaced.
        assertTrue(provider.insertedValues.isEmpty())
        assertTrue(!store.isShown(partReminder.key))
        assertEquals(1, shadowOf(notificationManager).allNotifications.size)
        assertEquals(
            appContext.getString(R.string.calendar_insert_error_no_calendar),
            ShadowToast.getTextOfLatestToast(),
        )
    }

    @Test
    fun hideMarksShownAndCancelsNotification() {
        grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ReminderNotifier.postReminder(appContext, partReminder)
        assertEquals(1, shadowOf(notificationManager).allNotifications.size)

        onReceiveWithAction(ReminderActionReceiver.ACTION_HIDE_REMINDER, partReminder)

        assertTrue(store.isShown(partReminder.shownKey))
        assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
        assertTrue(provider.insertedValues.isEmpty())
    }

    @Test
    fun addToCalendarWithoutPermissionStartsPermissionActivityWithPayload() {
        // Robolectric grants manifest permissions by default — deny explicitly.
        shadowOf(appContext).denyPermissions(Manifest.permission.WRITE_CALENDAR)
        onReceiveWithAction(ReminderActionReceiver.ACTION_ADD_TO_CALENDAR, partReminder)

        assertTrue(provider.insertedValues.isEmpty())
        val started = shadowOf(appContext).nextStartedActivity
        assertNotNull(started)
        assertEquals(
            ComponentName(appContext, ReminderPermissionActivity::class.java),
            started.component,
        )
        assertEquals(partReminder, ReminderExtras.get(started))
    }

    private fun grantPermissions(vararg permissions: String) {
        shadowOf(appContext).grantPermissions(*permissions)
    }

    private fun onReceiveWithAction(
        action: String,
        reminder: Reminder,
    ) {
        val intent =
            Intent(appContext, ReminderActionReceiver::class.java).apply {
                this.action = action
                ReminderExtras.put(this, reminder)
            }
        ReminderActionReceiver().onReceive(appContext, intent)
    }
}
