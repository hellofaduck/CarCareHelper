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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderCheckWorkerTest {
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
    fun postsPartAndInsuranceRemindersWithDedupeOnSecondRun() =
        runTest {
            fixture.seedVehicle()
            fixture.seedWornPart()
            fixture.seedOdometer(daysAgo = 0, km = 108_500)
            fixture.seedInsurance(daysLeft = 10)

            val firstRun = fixture.buildWorker().doWork()
            assertEquals(ListenableWorker.Result.success(), firstRun)

            val notifications = shadowOf(notificationManager).allNotifications
            assertEquals(2, notifications.size)
            val titles = notifications.map(::titleOf)
            assertTrue(titles.contains("Daily · Engine oil"))
            assertTrue(titles.contains("Daily · OSAGO"))

            val partNotification = notifications.first { titleOf(it) == "Daily · Engine oil" }
            assertEquals("reminders", partNotification.channelId)
            assertEquals("Replacement due soon. Due at 110,000 km", textOf(partNotification))
            assertEquals(2, partNotification.actions?.size)

            val insuranceNotification = notifications.first { titleOf(it) == "Daily · OSAGO" }
            assertTrue(textOf(insuranceNotification).contains("10 days left"))

            // Dedupe: clear what is posted, run again — shown keys must keep it silent.
            notificationManager.cancelAll()
            val secondRun = fixture.buildWorker().doWork()
            assertEquals(ListenableWorker.Result.success(), secondRun)
            assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
        }

    @Test
    fun secondCarGetsItsOwnReminders_andEveryTitleNamesItsCar() =
        runTest {
            val dailyId = fixture.seedVehicle("Daily")
            val weekendId = fixture.seedVehicle("Weekend")
            for (vehicleId in listOf(dailyId, weekendId)) {
                fixture.seedWornPart(vehicleId)
                fixture.seedOdometer(vehicleId = vehicleId, daysAgo = 0, km = 108_500)
            }

            fixture.buildWorker().doWork()

            // The same part exists on both cars: only the title tells them apart.
            val titles = shadowOf(notificationManager).allNotifications.map(::titleOf).sorted()
            assertEquals(listOf("Daily · Engine oil", "Weekend · Engine oil"), titles)
        }

    @Test
    fun carWithoutAName_isNamedByMakeAndModel_inTheTitle() =
        runTest {
            fixture.seedVehicle("")
            fixture.seedWornPart()
            fixture.seedOdometer(daysAgo = 0, km = 108_500)

            fixture.buildWorker().doWork()

            val notification = shadowOf(notificationManager).allNotifications.single()
            assertEquals("Toyota Corolla · Engine oil", titleOf(notification))
        }

    @Test
    fun withoutNotificationPermissionNothingIsPostedOrMarkedShown() =
        runTest {
            // Robolectric grants manifest permissions by default — deny explicitly.
            shadowOf(fixture.appContext).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            fixture.seedVehicle()
            fixture.seedWornPart()
            fixture.seedOdometer(daysAgo = 0, km = 108_500)
            fixture.seedInsurance(daysLeft = 10)

            val result = fixture.buildWorker().doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
            val partBasis = "${LocalDate.now().toEpochDay() - 30}|100000|10000|12"
            assertTrue(!fixture.store.isShown("part:1:APPROACHING#$partBasis"))
            assertTrue(!fixture.store.isShown("insurance:1:14#${LocalDate.now().toEpochDay() + 10}"))
        }
}
