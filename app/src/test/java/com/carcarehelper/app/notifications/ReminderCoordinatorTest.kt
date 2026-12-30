package com.carcarehelper.app.notifications

import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.TodoItemRepository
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
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * The coordinator is the missing trigger of the reminder schedule: it must
 * observe the reminder-relevant repository flows and re-schedule the check
 * whenever ANY of them changes — a part saved, a policy renewed, a plan
 * re-dated, an odometer reading logged, an oil check recorded, a personal
 * to-do written. Room's invalidation tracker drives the emissions on real
 * threads, so the test polls for the recorded scheduling calls with a
 * deadline instead of asserting on a fixed dispatch. The to-dos additionally
 * get a precision wake each (due-day midnight minus the lead), re-armed on
 * every snapshot through the injected lambdas.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderCoordinatorTest {
    private lateinit var fixture: ReminderWorkerFixture
    private lateinit var scope: CoroutineScope
    private lateinit var scheduled: AtomicInteger
    private lateinit var coordinator: ReminderCoordinator

    /** todoId → the delayMillis the wake hook last received. */
    private val scheduledWakes = ConcurrentHashMap<Long, Long>()

    /** The todoIds whose wake the cancel hook last received. */
    private val cancelledWakes = ConcurrentHashMap<Long, Int>()

    @Before
    fun setUp() {
        fixture = ReminderWorkerFixture()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scheduled = AtomicInteger(0)
        scheduledWakes.clear()
        cancelledWakes.clear()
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
                        todoItemRepository = TodoItemRepository(fixture.db.todoItemDao),
                    ),
                scope = scope,
                scheduleCheck = { scheduled.incrementAndGet() },
                scheduleTodoWake = { todoId, delayMillis -> scheduledWakes[todoId] = delayMillis },
                cancelTodoWake = { todoId -> cancelledWakes.merge(todoId, 1, Int::plus) },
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

            fixture.seedTodo(daysFromToday = 10, remindBeforeMinutes = 1440)
            awaitUntil("todo change") { scheduled.get() >= 6 }
        }

    @Test
    fun aTodoWithFutureDueAndLead_schedulesItsWakeWithTheRightMillis() =
        runBlocking {
            fixture.seedVehicle()
            coordinator.start()
            awaitUntil("initial snapshot") { scheduled.get() >= 1 }

            val dueDaysFromToday = 10L
            val leadMinutes = 1440
            val todoId = fixture.seedTodo(daysFromToday = dueDaysFromToday, remindBeforeMinutes = leadMinutes)

            awaitUntil("wake scheduled for the todo") { scheduledWakes.containsKey(todoId) }

            // The trigger is the due day's local midnight minus the lead; the
            // recorded delay counts from the emission's "now", so allow for
            // the milliseconds the assertion itself took.
            val triggerMillis =
                LocalDate
                    .ofEpochDay(LocalDate.now().toEpochDay() + dueDaysFromToday)
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli() - leadMinutes * MILLIS_PER_MINUTE
            val recorded = scheduledWakes.getValue(todoId)
            val drift = abs(recorded + System.currentTimeMillis() - triggerMillis)
            assertTrue(
                "expected ~${triggerMillis - System.currentTimeMillis()}ms, got $recorded",
                drift < DRIFT_TOLERANCE_MILLIS,
            )
        }

    @Test
    fun aTodoWithoutLeadOrWithPastTrigger_cancelsItsWake() =
        runBlocking {
            fixture.seedVehicle()
            coordinator.start()
            awaitUntil("initial snapshot") { scheduled.get() >= 1 }

            // No lead — nothing to wake up for, even with a due date.
            val noLeadId = fixture.seedTodo(daysFromToday = 10, remindBeforeMinutes = null)
            awaitUntil("no-lead todo cancelled its wake") { (cancelledWakes[noLeadId] ?: 0) >= 1 }
            assertTrue("no-lead todo must not schedule a wake", !scheduledWakes.containsKey(noLeadId))

            // Past trigger (due tomorrow with a lead longer than the time
            // left): the reminder is already due — cancel any stale wake.
            val pastTriggerId = fixture.seedTodo(daysFromToday = 1, remindBeforeMinutes = LEAD_MINUTES_OVER_A_DAY)
            awaitUntil("past-trigger todo cancelled its wake") { (cancelledWakes[pastTriggerId] ?: 0) >= 1 }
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
        const val MILLIS_PER_MINUTE = 60_000L

        /** A lead of 25 h: with the due day tomorrow, the trigger lands in the past. */
        const val LEAD_MINUTES_OVER_A_DAY = 25 * 60

        /** The wake-delay drift the assertion itself may introduce. */
        const val DRIFT_TOLERANCE_MILLIS = 30_000L
    }
}
