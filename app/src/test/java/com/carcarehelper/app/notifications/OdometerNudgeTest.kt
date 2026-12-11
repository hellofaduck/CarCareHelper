package com.carcarehelper.app.notifications

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OdometerNudgeTest {
    private lateinit var fixture: ReminderWorkerFixture
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        fixture = ReminderWorkerFixture()
        shadowOf(fixture.appContext).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notificationManager = fixture.appContext.getSystemService(NotificationManager::class.java)
    }

    @After
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun staleOdometerTriggersNudgeAndSnoozeSuppressesIt() =
        runTest {
            fixture.seedVehicle()
            fixture.seedOdometer(daysAgo = 25, km = 108_500)

            // Stale log (25 > 21 days) → exactly one notification, the nudge.
            fixture.buildWorker().doWork()
            val nudges = shadowOf(notificationManager).allNotifications
            assertEquals(1, nudges.size)
            assertEquals("Daily · Odometer not updated", titleOf(nudges.single()))

            // Snooze a week from the nudge's action.
            if (!WorkManager.isInitialized()) {
                WorkManagerTestInitHelper.initializeTestWorkManager(fixture.appContext)
            }
            val snoozeIntent =
                Intent(fixture.appContext, ReminderActionReceiver::class.java).apply {
                    action = ReminderActionReceiver.ACTION_SNOOZE_ODOMETER
                    putExtra(ReminderActionReceiver.EXTRA_SNOOZE_DAYS, 7)
                }
            ReminderActionReceiver().onReceive(fixture.appContext, snoozeIntent)

            // Pragmatic assertion per plan: the next-check gate moved ~a week ahead.
            val gate = fixture.store.odometerNudgeNextCheckEpochMs()
            val oneWeekAhead = System.currentTimeMillis() + 7L * 24 * 60 * 60 * 1000
            assertTrue(gate > System.currentTimeMillis())
            assertTrue(gate <= oneWeekAhead)

            // While snoozed the check stays silent…
            notificationManager.cancelAll()
            fixture.buildWorker().doWork()
            assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())

            // …and once the gate passes the nudge comes back.
            fixture.store.setOdometerNudgeNextCheckEpochMs(System.currentTimeMillis() - 1)
            fixture.buildWorker().doWork()
            assertEquals(1, shadowOf(notificationManager).allNotifications.size)
        }

    @Test
    fun severalStaleCars_getOneNudgeThatNamesThemAll() =
        runTest {
            fixture.seedVehicle("Daily")
            fixture.seedOdometer(daysAgo = 25, km = 108_500)
            fixture.seedVehicle("Weekend")
            fixture.seedOdometer(daysAgo = 40, km = 62_000)

            fixture.buildWorker().doWork()

            val nudges = shadowOf(notificationManager).allNotifications
            assertEquals(1, nudges.size)
            assertEquals("Odometer not updated", titleOf(nudges.single()))
            val text = textOf(nudges.single())
            assertTrue(text.contains("Daily") && text.contains("Weekend"))
        }

    @Test
    fun freshOdometerStaysSilent() =
        runTest {
            fixture.seedVehicle()
            fixture.seedOdometer(daysAgo = 20, km = 108_500)

            fixture.buildWorker().doWork()

            assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
        }

    @Test
    fun noOdometerEntriesAtAllStaysSilent() =
        runTest {
            fixture.seedVehicle()

            fixture.buildWorker().doWork()

            assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
        }
}
