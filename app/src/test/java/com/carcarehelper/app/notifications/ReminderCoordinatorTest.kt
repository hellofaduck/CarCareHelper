package com.carcarehelper.app.notifications

import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * The coordinator is the missing trigger of the reminder schedule: it must
 * observe the reminder-relevant repository flows and re-schedule the check
 * whenever ANY of them changes — a part saved, a policy renewed, a plan
 * re-dated, an odometer reading logged, an oil check recorded. Room's
 * invalidation tracker drives the emissions on real threads, so the test
 * polls for the recorded scheduling calls with a deadline instead of
 * asserting on a fixed dispatch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderCoordinatorTest {
    private lateinit var fixture: ReminderWorkerFixture
    private lateinit var scope: CoroutineScope
    private lateinit var scheduled: AtomicInteger
    private lateinit var coordinator: ReminderCoordinator

    @Before
    fun setUp() {
        fixture = ReminderWorkerFixture()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scheduled = AtomicInteger(0)
        coordinator =
            ReminderCoordinator(
                deps =
                    ReminderCoordinatorDeps(
                        vehicleRepository = VehicleRepository(fixture.db.vehicleDao()),
                        partRepository = PartRepository(fixture.db.partDao()),
                        insuranceRepository = InsuranceRepository(fixture.db.insuranceDao()),
                        plannedMaintenanceRepository = PlannedMaintenanceRepository(fixture.db.plannedMaintenanceDao()),
                        odometerRepository = OdometerRepository(fixture.db.odometerDao()),
                        oilRepository = OilRepository(fixture.db.oilCheckDao, fixture.db.oilReminderDao),
                    ),
                scope = scope,
                scheduleCheck = { scheduled.incrementAndGet() },
            )
    }

    @After
    fun tearDown() {
        scope.cancel()
        fixture.close()
    }

    @Test
    fun aDataChange_reschedulesTheCheck() =
        runBlocking {
            fixture.seedVehicle()
            coordinator.start()
            awaitUntil("initial snapshot scheduled a check") { scheduled.get() >= 1 }

            fixture.seedWornPart()

            awaitUntil("the part write scheduled another check") { scheduled.get() >= 2 }
        }

    @Test
    fun everyReminderRelevantStream_reschedulesTheCheck() =
        runBlocking {
            fixture.seedVehicle()
            coordinator.start()
            awaitUntil("initial snapshot") { scheduled.get() >= 1 }

            fixture.seedInsurance(daysLeft = 10)
            awaitUntil("insurance change") { scheduled.get() >= 2 }

            fixture.seedOdometer(daysAgo = 0, km = 42_000)
            awaitUntil("odometer change") { scheduled.get() >= 3 }

            fixture.seedPlan(daysFromToday = 10)
            awaitUntil("plan change") { scheduled.get() >= 4 }

            fixture.seedOilCheck(daysAgo = 30, levelPercent = 60)
            awaitUntil("oil check change") { scheduled.get() >= 5 }
        }

    @Test
    fun aChangeOutsideTheReminderInputs_doesNotReschedule() =
        runBlocking {
            fixture.seedVehicle()
            coordinator.start()
            awaitUntil("initial snapshot") { scheduled.get() >= 1 }

            // An archived (replaced) part never enters the active-parts flow:
            // the snapshot stays equal and distinctUntilChanged swallows it.
            fixture.db.partDao().upsert(
                PartEntity(
                    vehicleId = 1L,
                    name = "Old pads",
                    installedEpochDay = 20_000,
                    intervalMonths = 12,
                    status = PartStatus.REPLACED,
                    removedEpochDay = 20_100,
                ),
            )

            // Settle long enough for the invalidation to have arrived had it
            // caused a snapshot change — then require exactly one call.
            Thread.sleep(SETTLE_MILLIS)
            assertTrue(
                "a non-reminder-relevant write must not reschedule, calls: ${scheduled.get()}",
                scheduled.get() == 1,
            )
        }

    /** Polls until [condition] holds or the deadline passes, then asserts it. */
    private fun awaitUntil(
        label: String,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + AWAIT_TIMEOUT_MILLIS
        while (!condition() && System.currentTimeMillis() < deadline) {
            Thread.sleep(AWAIT_POLL_MILLIS)
        }
        assertTrue(label, condition())
    }

    private companion object {
        const val AWAIT_TIMEOUT_MILLIS = 15_000L
        const val AWAIT_POLL_MILLIS = 25L
        const val SETTLE_MILLIS = 500L
    }
}
