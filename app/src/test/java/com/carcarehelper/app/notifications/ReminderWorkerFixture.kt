package com.carcarehelper.app.notifications

import android.app.Application
import android.app.Notification
import android.content.Context
import androidx.room.Room
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.OilCheckEntity
import com.carcarehelper.app.data.db.entity.OilReminderEntity
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.TodoItemParams
import com.carcarehelper.app.data.repository.TodoItemRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate

/**
 * Shared Robolectric fixture for notification tests: in-memory Room with the
 * real repositories, a real SharedPreferences-backed store and a worker
 * wired via [TestListenableWorkerBuilder] so the full doWork path runs.
 */
class ReminderWorkerFixture {
    val appContext: Application = RuntimeEnvironment.getApplication()
    val store = SharedPrefsShownReminderStore(appContext)
    val db: CarCareDatabase =
        Room
            .inMemoryDatabaseBuilder(appContext, CarCareDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    private var vehicleId: Long = 0L

    val decisionStore = SharedPrefsReminderDecisionStore(appContext)

    fun deps(): ReminderWorkerDeps =
        ReminderWorkerDeps(
            vehicleRepository = VehicleRepository(db.vehicleDao()),
            partRepository = PartRepository(db.partDao()),
            insuranceRepository = InsuranceRepository(db.insuranceDao()),
            odometerRepository = OdometerRepository(db.odometerDao()),
            oilRepository = OilRepository(db.oilCheckDao, db.oilReminderDao),
            plannedMaintenanceRepository = PlannedMaintenanceRepository(db.plannedMaintenanceDao()),
            todoItemRepository = TodoItemRepository(db.todoItemDao),
            shownStore = store,
            decisionStore = decisionStore,
            notifier = ReminderNotifier,
        )

    fun buildWorker(): ReminderCheckWorker {
        val deps = deps()
        val factory =
            object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    className: String,
                    workerParameters: WorkerParameters,
                ): ListenableWorker? = FixtureWorker(appContext, workerParameters, deps)
            }
        return TestListenableWorkerBuilder<ReminderCheckWorker>(appContext)
            .setWorkerFactory(factory)
            .build()
    }

    fun seedVehicle(name: String = "Daily"): Long =
        runBlocking {
            vehicleId =
                db.vehicleDao().upsert(
                    VehicleEntity(
                        name = name,
                        make = "Toyota",
                        model = "Corolla",
                        createdAtEpochDay = LocalDate.now().toEpochDay() - 400,
                    ),
                )
            vehicleId
        }

    /** Active engine oil at 85% km wear (108,500 of a 10,000 km interval from 100,000). */
    fun seedWornPart(vehicleId: Long = this.vehicleId) {
        runBlocking {
            db.partDao().upsert(
                PartEntity(
                    vehicleId = vehicleId,
                    name = "Engine oil",
                    tag = "engine",
                    installedEpochDay = LocalDate.now().toEpochDay() - 30,
                    installedKm = 100_000,
                    intervalKm = 10_000,
                    intervalMonths = 12,
                    status = PartStatus.ACTIVE,
                ),
            )
        }
    }

    fun seedInsurance(
        daysLeft: Long,
        vehicleId: Long = this.vehicleId,
    ) {
        runBlocking {
            db.insuranceDao().upsert(
                InsuranceEntity(
                    vehicleId = vehicleId,
                    typeName = "OSAGO",
                    endEpochDay = LocalDate.now().toEpochDay() + daysLeft,
                ),
            )
        }
    }

    fun seedOdometer(
        daysAgo: Long,
        km: Int,
        vehicleId: Long = this.vehicleId,
    ) {
        runBlocking {
            db.odometerDao().insert(
                OdometerEntryEntity(
                    vehicleId = vehicleId,
                    epochDay = LocalDate.now().toEpochDay() - daysAgo,
                    km = km,
                ),
            )
        }
    }

    /** One open plan with a due date [daysFromToday] days away (negative = past); null = no date. */
    fun seedPlan(
        daysFromToday: Long? = null,
        title: String = "Replace brake fluid",
        dueKm: Int? = null,
        vehicleId: Long = this.vehicleId,
    ): Long =
        runBlocking {
            db.plannedMaintenanceDao().upsert(
                PlannedMaintenanceEntity(
                    vehicleId = vehicleId,
                    title = title,
                    dueEpochDay = daysFromToday?.let { LocalDate.now().toEpochDay() + it },
                    dueKm = dueKm,
                    status = PlannedMaintenanceStatus.PLANNED,
                ),
            )
        }

    /**
     * One active personal to-do with its due [daysFromToday] days away and an
     * optional reminder lead; returns the new row's id.
     */
    fun seedTodo(
        daysFromToday: Long? = null,
        title: String = "Buy winter tires",
        remindBeforeMinutes: Int? = null,
        vehicleId: Long = this.vehicleId,
    ): Long =
        runBlocking {
            TodoItemRepository(db.todoItemDao).save(
                TodoItemParams(
                    vehicleId = vehicleId,
                    title = title,
                    dueAtEpochDay = daysFromToday?.let { LocalDate.now().toEpochDay() + it },
                    remindBeforeMinutes = remindBeforeMinutes,
                    createdAtEpochDay = LocalDate.now().toEpochDay(),
                ),
            )
        }

    /** Oil check reminder config: a 14-day interval by default. */
    fun seedOilReminder(
        intervalDays: Int = 14,
        vehicleId: Long = this.vehicleId,
    ) {
        runBlocking {
            db.oilReminderDao.upsert(OilReminderEntity(vehicleId = vehicleId, intervalDays = intervalDays))
        }
    }

    /** One recorded oil level check [daysAgo] days back. */
    fun seedOilCheck(
        daysAgo: Long,
        levelPercent: Int,
        vehicleId: Long = this.vehicleId,
    ) {
        runBlocking {
            db.oilCheckDao.insert(
                OilCheckEntity(
                    vehicleId = vehicleId,
                    epochDay = LocalDate.now().toEpochDay() - daysAgo,
                    odometerKm = null,
                    levelPercent = levelPercent,
                ),
            )
        }
    }

    fun close() {
        db.close()
    }

    private class FixtureWorker(
        context: Context,
        workerParameters: WorkerParameters,
        private val fixtureDeps: ReminderWorkerDeps,
    ) : ReminderCheckWorker(context, workerParameters) {
        override fun createDeps(): ReminderWorkerDeps = fixtureDeps
    }
}

/** Notification title from the extras bundle, shared by notification tests. */
internal fun titleOf(notification: Notification): String =
    notification
        .extras
        .getCharSequence(Notification.EXTRA_TITLE)
        .toString()

/** Notification text from the extras bundle, shared by notification tests. */
internal fun textOf(notification: Notification): String =
    notification
        .extras
        .getCharSequence(Notification.EXTRA_TEXT)
        .toString()
