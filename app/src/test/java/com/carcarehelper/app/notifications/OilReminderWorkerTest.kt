package com.carcarehelper.app.notifications

import android.Manifest
import android.app.NotificationManager
import androidx.work.ListenableWorker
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
import java.time.LocalDate

/**
 * The oil check reminder through the full [ReminderCheckWorker] path (pattern
 * of [ReminderCheckWorkerTest]): a configured interval plus a stale-enough
 * last check posts «Проверить уровень масла», a missing check or a missing
 * config posts nothing, and a snoozed subject stays quiet via subjectKey/basis.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OilReminderWorkerTest {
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
    fun staleCheck_pastItsInterval_postsTheOilReminder() =
        runTest {
            fixture.seedVehicle()
            fixture.seedOilReminder(intervalDays = 14)
            fixture.seedOilCheck(daysAgo = 20, levelPercent = 70)

            val result = fixture.buildWorker().doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            val notification = shadowOf(notificationManager).allNotifications.single()
            assertEquals("Daily · Check the oil level", titleOf(notification))
            // The due date itself is locale-formatted; the wording is what matters here.
            assertTrue(textOf(notification).startsWith("Check overdue. Due on "))
            // The shown key carries the level AND the basis (check date +
            // interval), so a fresh check starts a new notify cycle.
            val lastCheckEpochDay = LocalDate.now().toEpochDay() - 20
            assertTrue(fixture.store.isShown("oil:1:OVERDUE#$lastCheckEpochDay|14"))
        }

    @Test
    fun freshCheck_staysSilent() =
        runTest {
            fixture.seedVehicle()
            fixture.seedOilReminder(intervalDays = 30)
            fixture.seedOilCheck(daysAgo = 5, levelPercent = 95)

            fixture.buildWorker().doWork()

            assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
        }

    @Test
    fun noCheckRecorded_noReminderEvenWithConfig() =
        runTest {
            fixture.seedVehicle()
            fixture.seedOilReminder(intervalDays = 7)

            fixture.buildWorker().doWork()

            assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
        }

    @Test
    fun noConfig_noReminderEvenWithStaleChecks() =
        runTest {
            fixture.seedVehicle()
            fixture.seedOilCheck(daysAgo = 90, levelPercent = 40)

            fixture.buildWorker().doWork()

            assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
        }

    @Test
    fun snoozedSubject_staysQuiet_untilANewCheckChangesTheBasis() =
        runTest {
            fixture.seedVehicle()
            fixture.seedOilReminder(intervalDays = 14)
            fixture.seedOilCheck(daysAgo = 20, levelPercent = 70)
            val lastCheckEpochDay =
                java.time.LocalDate
                    .now()
                    .toEpochDay() - 20
            fixture.decisionStore.snooze(
                subjectKey = "oil:1",
                basis = "$lastCheckEpochDay|14",
                untilEpochDay =
                    java.time.LocalDate
                        .now()
                        .toEpochDay() + 7,
            )

            fixture.buildWorker().doWork()
            assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())

            // A fresh check changes the basis: the snooze no longer applies.
            fixture.seedOilCheck(daysAgo = 18, levelPercent = 65)
            notificationManager.cancelAll()
            fixture.buildWorker().doWork()
            assertEquals(1, shadowOf(notificationManager).allNotifications.size)
        }
}
