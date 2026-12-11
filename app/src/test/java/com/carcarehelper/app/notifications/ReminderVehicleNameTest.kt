package com.carcarehelper.app.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.core.wear.WearThreshold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Every reminder names the car it belongs to — in the notification title, in
 * the calendar event and across the trip through the notification actions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderVehicleNameTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun reminder(vehicleName: String?) =
        Reminder(
            key = "part:1:OVERDUE",
            name = "Engine oil",
            threshold = WearThreshold.OVERDUE,
            level = null,
            dueAtEpochDay = null,
            dueAtKm = 43_786,
            vehicleName = vehicleName,
        )

    private fun allowNotifications() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun title_leadsWithTheCar() {
        assertEquals("Volga Sigma · Engine oil", ReminderTexts.title(context, reminder("Volga Sigma")))
    }

    @Test
    fun title_fallsBackToThePartName_whenTheCarIsUnknown() {
        assertEquals("Engine oil", ReminderTexts.title(context, reminder(vehicleName = null)))
    }

    @Test
    fun calendarEventTitle_keepsTheCar() {
        assertEquals(
            "Volga Sigma · Engine oil: replacement",
            ReminderTexts.calendarEventTitle(context, reminder("Volga Sigma")),
        )
    }

    @Test
    fun vehicleNameSurvivesTheTripThroughNotificationActions() {
        val intent = Intent()

        ReminderExtras.put(intent, reminder("Volga Sigma"))

        assertEquals(reminder("Volga Sigma"), ReminderExtras.get(intent))
    }

    @Test
    fun nudgeForOneCar_namesItInTheTitle() {
        allowNotifications()

        ReminderNotifier.postOdometerNudge(context, daysSinceLastEntry = 25, vehicleName = "Volga Sigma")

        val notification = postedNotifications().single()
        assertEquals("Volga Sigma · Odometer not updated", titleOf(notification))
        assertEquals("Last reading was 25 days ago. Add a fresh one.", textOf(notification))
    }

    @Test
    fun nudgeForSeveralCars_listsThemInOneNotification() {
        allowNotifications()

        ReminderNotifier.postOdometerNudgeForVehicles(context, listOf("Volga Sigma", "Honda Jazz"))

        val notification = postedNotifications().single()
        assertEquals("Odometer not updated", titleOf(notification))
        val text = textOf(notification)
        assertTrue(text.contains("Volga Sigma") && text.contains("Honda Jazz"))
    }

    private fun postedNotifications(): List<Notification> =
        shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications
}

/** The immediate check that delivers what is due once notifications are allowed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderSchedulerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun checkNow_isQueued_howeverOftenItIsAsked() {
        if (!WorkManager.isInitialized()) {
            WorkManagerTestInitHelper.initializeTestWorkManager(context)
        }
        val workManager = WorkManager.getInstance(context)

        ReminderScheduler.scheduleCheckNow(context)
        ReminderScheduler.scheduleCheckNow(context)

        val checks = workManager.getWorkInfosForUniqueWork(ReminderScheduler.CHECK_NOW_WORK_NAME).get()
        assertTrue("the immediate check must be queued", checks.isNotEmpty())
        assertTrue("KEEP must not queue a second pending check", checks.count { !it.state.isFinished } <= 1)
    }
}
