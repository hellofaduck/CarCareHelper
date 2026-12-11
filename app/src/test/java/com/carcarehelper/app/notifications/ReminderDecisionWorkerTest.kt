package com.carcarehelper.app.notifications

import android.Manifest
import android.app.NotificationManager
import com.carcarehelper.app.data.db.entity.PartStatus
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
 * A reminder silenced on the Plan tab stays silent in the notification shade
 * too, and returns by itself once its snooze runs out or its basis changes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderDecisionWorkerTest {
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
    fun dismissedPart_isNeverPosted_thePolicyBesideItStillIs() =
        runTest {
            fixture.seedVehicle()
            fixture.seedWornPart()
            fixture.seedOdometer(daysAgo = 0, km = 108_500)
            fixture.seedInsurance(daysLeft = 10)
            fixture.decisionStore.dismiss("part:1", basis = "${LocalDate.now().toEpochDay() - 30}|100000|10000|12")

            fixture.buildWorker().doWork()

            val titles = shadowOf(notificationManager).allNotifications.map(::titleOf)
            assertEquals(listOf("Daily · OSAGO"), titles)
        }

    @Test
    fun dismissedPart_returnsOnceItIsInstalledAnew() =
        runTest {
            fixture.seedVehicle()
            fixture.seedWornPart()
            fixture.seedOdometer(daysAgo = 0, km = 108_500)
            val basis = "${LocalDate.now().toEpochDay() - 30}|100000|10000|12"
            fixture.decisionStore.dismiss("part:1", basis = basis)

            fixture.buildWorker().doWork()
            assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())

            // «Заменить»: the old part archived, its copy installed further on.
            fixture.db.partDao().markStatusAndRemoval(1, PartStatus.REPLACED, 0L, 108_500)
            fixture.seedWornPart()
            fixture.buildWorker().doWork()

            val titles = shadowOf(notificationManager).allNotifications.map(::titleOf)
            assertEquals(listOf("Daily · Engine oil"), titles)
        }

    @Test
    fun snoozedPolicy_isQuietUntilItsDay() =
        runTest {
            fixture.seedVehicle()
            fixture.seedInsurance(daysLeft = 10)
            fixture.decisionStore.snooze(
                "insurance:1",
                basis = (LocalDate.now().toEpochDay() + 10).toString(),
                untilEpochDay = LocalDate.now().toEpochDay(),
            )

            fixture.buildWorker().doWork()
            assertTrue(
                "snoozed through today: nothing posted",
                shadowOf(notificationManager).allNotifications.isEmpty(),
            )

            // Tomorrow the snooze has run out.
            fixture.decisionStore.snooze(
                "insurance:1",
                basis = (LocalDate.now().toEpochDay() + 10).toString(),
                untilEpochDay =
                    LocalDate.now().toEpochDay() - 1,
            )
            fixture.buildWorker().doWork()
            assertEquals(listOf("Daily · OSAGO"), shadowOf(notificationManager).allNotifications.map(::titleOf))
        }

    @Test
    fun basisChanged_remindsAgain() =
        runTest {
            fixture.seedVehicle()
            fixture.seedInsurance(daysLeft = 10)
            // Dismissed while the policy ended on another day.
            fixture.decisionStore.dismiss("insurance:1", basis = "1")

            fixture.buildWorker().doWork()

            assertEquals(listOf("Daily · OSAGO"), shadowOf(notificationManager).allNotifications.map(::titleOf))
        }
}
