package com.carcarehelper.app.notifications

import android.Manifest
import android.app.NotificationManager
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.InsuranceType
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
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
 * The due-transition contract of the reminder check, both directions of the
 * time axis and of a data edit:
 *
 * - an item that BECOMES due (its due cycle starts, or a NEW cycle starts
 *   after a renewal) actually posts — the old dedup marked subject-level keys
 *   forever, so the second due cycle of the same policy or part never
 *   notified again;
 * - an item a data edit moved OUT of its due state (renewal, a fresh check, a
 *   completed plan) has its stale notification cancelled, not left to rot in
 *   the shade.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderTransitionTest {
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
    fun renewedPolicy_suppressesStaleNotification_andANewDueCycleNotifiesAgain() =
        runTest {
            fixture.seedVehicle()
            fixture.seedInsurance(daysLeft = 10)

            fixture.buildWorker().doWork()
            assertEquals(1, shadowOf(notificationManager).allNotifications.size)

            // Renewal: same policy row, an end date far outside every level.
            fixture.db.insuranceDao().upsert(
                InsuranceEntity(
                    id = 1L,
                    vehicleId = 1L,
                    type = InsuranceType.OSAGO,
                    endEpochDay = LocalDate.now().toEpochDay() + 200,
                ),
            )
            fixture.buildWorker().doWork()
            assertTrue(
                "the pre-renewal notification must be swept away",
                shadowOf(notificationManager).allNotifications.isEmpty(),
            )

            // The renewed policy expires in its turn: the SAME subject and
            // level notify again — this is what the subject-level shown key
            // used to swallow forever.
            fixture.db.insuranceDao().upsert(
                InsuranceEntity(
                    id = 1L,
                    vehicleId = 1L,
                    type = InsuranceType.OSAGO,
                    endEpochDay = LocalDate.now().toEpochDay() + 10,
                ),
            )
            fixture.buildWorker().doWork()
            assertEquals(1, shadowOf(notificationManager).allNotifications.size)
        }

    @Test
    fun partServiced_suppressesItsNotification_andAWornOutAgainCycleNotifies() =
        runTest {
            fixture.seedVehicle()
            fixture.seedWornPart()
            fixture.seedOdometer(daysAgo = 0, km = 108_500)

            fixture.buildWorker().doWork()
            assertEquals(1, shadowOf(notificationManager).allNotifications.size)

            // «Сбросить износ» at a lower odometer: the part becomes overdue
            // on a NEW basis (90_000 install point). The soon-notification is
            // replaced by exactly one overdue notification.
            fixture.db.partDao().markServiced(1L, LocalDate.now().toEpochDay() - 30, 90_000)
            fixture.seedOdometer(daysAgo = 0, km = 108_500)
            fixture.buildWorker().doWork()

            val notifications = shadowOf(notificationManager).allNotifications
            assertEquals(1, notifications.size)
            assertTrue(textOf(notifications.single()).startsWith("Replacement overdue"))
        }

    @Test
    fun planBecomesDue_notifies_andCompletingItSweepsTheNotification() =
        runTest {
            fixture.seedVehicle()
            fixture.seedPlan(daysFromToday = -2)

            fixture.buildWorker().doWork()
            val notification = shadowOf(notificationManager).allNotifications.single()
            assertEquals("Daily · Replace brake fluid", titleOf(notification))
            assertTrue(textOf(notification).startsWith("Replacement overdue"))
            assertTrue(textOf(notification).contains("Due on"))

            // The user marks the plan done: it leaves the open plans, and the
            // notification goes with it on the next check.
            fixture.db.plannedMaintenanceDao().setStatus(1L, PlannedMaintenanceStatus.DONE)
            fixture.buildWorker().doWork()
            assertTrue(
                "a completed plan's notification must be cancelled",
                shadowOf(notificationManager).allNotifications.isEmpty(),
            )
        }

    @Test
    fun approachingPlan_notifiesSoon_withItsDueDate() =
        runTest {
            fixture.seedVehicle()
            fixture.seedPlan(daysFromToday = 10)

            fixture.buildWorker().doWork()

            val notification = shadowOf(notificationManager).allNotifications.single()
            assertTrue(textOf(notification).startsWith("Replacement due soon"))
        }

    @Test
    fun planAtItsOdometer_notifiesEvenWithoutADate() =
        runTest {
            fixture.seedVehicle()
            fixture.seedPlan(daysFromToday = null, dueKm = 100_000)
            fixture.seedOdometer(daysAgo = 0, km = 101_000)

            fixture.buildWorker().doWork()

            val notification = shadowOf(notificationManager).allNotifications.single()
            assertTrue(textOf(notification).startsWith("Replacement overdue"))
        }

    @Test
    fun withoutPermission_theSweepStillCancelsStaleNotifications() =
        runTest {
            fixture.seedVehicle()
            fixture.seedInsurance(daysLeft = 10)
            fixture.buildWorker().doWork()
            assertEquals(1, shadowOf(notificationManager).allNotifications.size)

            // Permission revoked, then the policy renewed: no NEW notification
            // may post, and the stale one still leaves the shade.
            shadowOf(fixture.appContext).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            fixture.db.insuranceDao().upsert(
                InsuranceEntity(
                    id = 1L,
                    vehicleId = 1L,
                    type = InsuranceType.OSAGO,
                    endEpochDay = LocalDate.now().toEpochDay() + 200,
                ),
            )
            fixture.buildWorker().doWork()

            assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
        }

    @Test
    fun dataChangeCheck_runsTheRealWorkerFromTheContainerAndSucceeds() {
        if (!WorkManager.isInitialized()) {
            WorkManagerTestInitHelper.initializeTestWorkManager(fixture.appContext)
        }
        fixture.seedVehicle()

        // The data-change path enqueues the PRODUCTION worker (deps resolved
        // from CarCareApp's container, unlike the fixture-injected runs above).
        // The test harness's synchronous executor runs it immediately: it must
        // complete against a real garage without crashing or failing.
        ReminderScheduler.scheduleDataChangeCheck(fixture.appContext)
        Thread.sleep(SYNC_RUN_SETTLE_MILLIS)

        val infos =
            WorkManager
                .getInstance(fixture.appContext)
                .getWorkInfosForUniqueWork(ReminderScheduler.CHECK_NOW_WORK_NAME)
                .get()
        assertTrue("the data-change check must be enqueued", infos.isNotEmpty())
        assertTrue(
            "the data-change check must succeed, states: ${infos.map { it.state }}",
            infos.none { it.state == WorkInfo.State.FAILED },
        )
    }

    @Test
    fun workerStaysSuccessful() =
        runTest {
            fixture.seedVehicle()
            fixture.seedPlan(daysFromToday = 3)
            assertEquals(ListenableWorker.Result.success(), fixture.buildWorker().doWork())
        }

    private companion object {
        const val SYNC_RUN_SETTLE_MILLIS = 500L
    }
}
