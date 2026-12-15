package com.carcarehelper.app.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.provider.CalendarContract
import android.provider.Settings
import com.carcarehelper.app.R
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.core.wear.WearThreshold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import java.time.LocalDate

/**
 * The permission activity must survive recreation while the system permission
 * dialog is up: the pending reminder is re-packed into saved instance state
 * (the way [ReminderExtras] packs Intents) and, once the permissions arrive,
 * the insert happens exactly once — previously a recreated activity delivered
 * the granted result into a callback whose `pendingReminder` field was still
 * empty, so nothing happened at all.
 *
 * The runtime request is a single RequestMultiplePermissions
 * for READ_CALENDAR + WRITE_CALENDAR: with write alone the pick-calendar
 * query throws SecurityException and the action failed with a misleading
 * "no writable calendar" toast.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderPermissionActivityTest {
    private lateinit var appContext: Application
    private lateinit var notificationManager: NotificationManager
    private lateinit var store: SharedPrefsShownReminderStore
    private lateinit var provider: FakeCalendarProvider

    private val reminder =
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
    fun recreatedFromSavedStateWithPermissionGranted_insertsMarksShownAndCancels() {
        grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        grantCalendarPermissions()
        ReminderNotifier.postReminder(appContext, reminder)
        assertEquals(1, shadowOf(notificationManager).allNotifications.size)

        // The intent carries NO payload: everything must come from the saved state.
        Robolectric
            .buildActivity(ReminderPermissionActivity::class.java, intentWithoutPayload())
            .create(savedStateWith(reminder))

        assertEquals(1, provider.insertedValues.size)
        assertTrue(store.isShown(reminder.shownKey))
        assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
        assertEquals(
            appContext.getString(R.string.calendar_insert_success),
            ShadowToast.getTextOfLatestToast(),
        )
    }

    @Test
    fun singleRequestCarriesBothCalendarPermissions() {
        val controller = startedActivityWithDialogUp()

        val request = shadowOf(controller.get()).lastRequestedPermission

        assertEquals(
            listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
            request.requestedPermissions.toList(),
        )
        assertTrue(provider.insertedValues.isEmpty())
    }

    @Test
    fun grantedResultDeliveredAfterRequest_insertsExactlyOnce() {
        val controller = startedActivityWithDialogUp()
        val requestCode = shadowOf(controller.get()).lastRequestedPermission.requestCode

        // The user grants both in the system dialog; the result is delivered to
        // the started activity with the reminder restored from saved instance state.
        grantCalendarPermissions()
        controller.get().activityResultRegistry.dispatchResult(requestCode, allGranted())
        // A late duplicate delivery (registry re-delivery after recreation)
        // must not create a second event.
        controller.get().activityResultRegistry.dispatchResult(requestCode, allGranted())

        assertEquals(1, provider.insertedValues.size)
        assertTrue(store.isShown(reminder.shownKey))
        assertEquals(
            appContext.getString(R.string.calendar_insert_success),
            ShadowToast.getTextOfLatestToast(),
        )
    }

    @Test
    fun partialGrant_isDenied_noInsertAndSettingsOpened() {
        // READ granted, WRITE refused (or vice versa): the insert still cannot
        // run, so the result must be handled exactly like a full denial.
        val controller = startedActivityWithDialogUp()
        val requestCode = shadowOf(controller.get()).lastRequestedPermission.requestCode

        controller
            .get()
            .activityResultRegistry
            .dispatchResult(
                requestCode,
                mapOf(
                    Manifest.permission.READ_CALENDAR to true,
                    Manifest.permission.WRITE_CALENDAR to false,
                ),
            )

        assertTrue(provider.insertedValues.isEmpty())
        assertFalse(store.isShown(reminder.shownKey))
        // Robolectric never shows a rationale => permanent denial => settings.
        val started = shadowOf(appContext).nextStartedActivity
        assertNotNull(started)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
    }

    @Test
    fun deniedResult_handledGracefully_noInsertAndSettingsOpened() {
        val controller = startedActivityWithDialogUp()
        val requestCode = shadowOf(controller.get()).lastRequestedPermission.requestCode

        controller
            .get()
            .activityResultRegistry
            .dispatchResult(
                requestCode,
                mapOf(
                    Manifest.permission.READ_CALENDAR to false,
                    Manifest.permission.WRITE_CALENDAR to false,
                ),
            )

        assertTrue(provider.insertedValues.isEmpty())
        assertFalse(store.isShown(reminder.shownKey))
        assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
        val started = shadowOf(appContext).nextStartedActivity
        assertNotNull(started)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
    }

    @Test
    fun recreatedWhileDialogUp_grantedOnRecreation_insertsFromSavedStateOnce() {
        val controller =
            Robolectric
                .buildActivity(ReminderPermissionActivity::class.java, intentWithPayload())
                .create()
        assertTrue(provider.insertedValues.isEmpty())

        // The dialog destroys the activity underneath itself; by the time the
        // activity is recreated the permission is already granted.
        grantCalendarPermissions()
        controller.recreate()

        assertEquals(1, provider.insertedValues.size)
        assertTrue(store.isShown(reminder.shownKey))
        assertEquals(
            appContext.getString(R.string.calendar_insert_success),
            ShadowToast.getTextOfLatestToast(),
        )
    }

    @Test
    fun staleLaunchWithoutPayload_showsFeedbackAndKeepsNotificationRetryable() {
        // Issue #9 hardening: a launch whose extras were lost must never be a
        // silent no-op. The notification stays so the action can be retried.
        grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ReminderNotifier.postReminder(appContext, reminder)
        assertEquals(1, shadowOf(notificationManager).allNotifications.size)

        Robolectric
            .buildActivity(ReminderPermissionActivity::class.java, intentWithoutPayload())
            .create()

        assertEquals(
            appContext.getString(R.string.calendar_insert_error_stale),
            ShadowToast.getTextOfLatestToast(),
        )
        assertTrue(provider.insertedValues.isEmpty())
        assertFalse(store.isShown(reminder.shownKey))
        assertEquals(1, shadowOf(notificationManager).allNotifications.size)
    }

    @Test
    fun grantedResultButNoWritableCalendar_failureSurfacedAndNotificationKept() {
        grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ReminderNotifier.postReminder(appContext, reminder)
        assertEquals(1, shadowOf(notificationManager).allNotifications.size)
        val controller = startedActivityWithDialogUp()
        val requestCode = shadowOf(controller.get()).lastRequestedPermission.requestCode
        provider.calendarsCursor = null

        grantCalendarPermissions()
        controller.get().activityResultRegistry.dispatchResult(requestCode, allGranted())

        assertEquals(
            appContext.getString(R.string.calendar_insert_error_no_calendar),
            ShadowToast.getTextOfLatestToast(),
        )
        assertTrue(provider.insertedValues.isEmpty())
        // The failure must stay retryable: shown is not marked, the
        // notification is not cancelled.
        assertFalse(store.isShown(reminder.shownKey))
        assertEquals(1, shadowOf(notificationManager).allNotifications.size)
    }

    @Test
    fun overdueReminderWithPermission_opensReschedulePickerInsteadOfInserting() {
        // Issue #29: the due day is already in the past — nothing must be
        // inserted until the user picks the day; the notification stays so the
        // action remains retryable while the picker is up.
        grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val overdue = reminder.copy(dueAtEpochDay = LocalDate.now().toEpochDay() - 1)
        ReminderNotifier.postReminder(appContext, overdue)
        grantCalendarPermissions()
        val controller =
            Robolectric
                .buildActivity(ReminderPermissionActivity::class.java, intentWithPayload(overdue))
                .setup()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(provider.insertedValues.isEmpty())
        assertFalse(store.isShown(overdue.shownKey))
        assertTrue(shadowOf(notificationManager).allNotifications.isNotEmpty())
        assertFalse(controller.get().isFinishing)
        // The picker is the dialog window on top of the translucent activity.
        val picker = ShadowDialog.getLatestDialog()
        assertNotNull(picker)
        assertTrue(picker.isShowing)
    }

    @Test
    fun notOverdueReminderWithFutureDate_insertsStraightOnThatDay() {
        grantCalendarPermissions()
        val dueDay = LocalDate.now().toEpochDay() + 3
        val future = reminder.copy(dueAtEpochDay = dueDay)

        Robolectric
            .buildActivity(ReminderPermissionActivity::class.java, intentWithPayload(future))
            .create()

        assertEquals(1, provider.insertedValues.size)
        assertEquals(
            dueDay * MILLIS_PER_DAY,
            provider.insertedValues.single().getAsLong(CalendarContract.Events.DTSTART),
        )
        assertTrue(store.isShown(future.shownKey))
    }

    @Test
    fun successfulInsert_tracksTheEventIdForLaterCleanup() {
        // Issue #30: the created event's provider id lands in the link store,
        // keyed by the reminder key — the memory CalendarEventCleaner sweeps
        // when the reminder's source entity is deleted.
        grantCalendarPermissions()
        val linkStore = SharedPrefsCalendarEventLinkStore(appContext)

        Robolectric
            .buildActivity(ReminderPermissionActivity::class.java, intentWithPayload())
            .create()

        assertEquals(1, provider.insertedValues.size)
        assertEquals(1L, linkStore.eventIdFor(reminder.key))
    }

    private fun startedActivityWithDialogUp() =
        Robolectric
            .buildActivity(ReminderPermissionActivity::class.java, intentWithPayload())
            .create()
            .start()

    private fun allGranted(): Map<String, Boolean> =
        mapOf(
            Manifest.permission.READ_CALENDAR to true,
            Manifest.permission.WRITE_CALENDAR to true,
        )

    private fun intentWithPayload(target: Reminder = reminder): Intent =
        Intent(appContext, ReminderPermissionActivity::class.java).apply {
            action = ReminderActionReceiver.ACTION_ADD_TO_CALENDAR
            ReminderExtras.put(this, target)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    private fun intentWithoutPayload(): Intent = Intent(appContext, ReminderPermissionActivity::class.java)

    private fun savedStateWith(target: Reminder): Bundle = Bundle().apply { ReminderExtras.put(this, target) }

    private fun grantPermissions(vararg permissions: String) {
        shadowOf(appContext).grantPermissions(*permissions)
    }

    private fun grantCalendarPermissions() {
        grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    }

    private companion object {
        const val MILLIS_PER_DAY = 86_400_000L
    }
}
