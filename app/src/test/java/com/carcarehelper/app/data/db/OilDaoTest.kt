package com.carcarehelper.app.data.db

import androidx.room.Room
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.repository.OilCheckParams
import com.carcarehelper.app.data.repository.OilRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * [com.carcarehelper.app.data.repository.OilRepository] over the real DAOs
 * (pattern of PartDaoTest): checks record and stream back newest first, the
 * reminder config upserts/deletes, and the level guard rejects nonsense.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OilDaoTest {
    private lateinit var db: CarCareDatabase
    private lateinit var repository: OilRepository
    private var vehicleId: Long = 0L

    @Before
    fun setUp() {
        db =
            Room
                .inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    CarCareDatabase::class.java,
                ).allowMainThreadQueries()
                .build()
        repository = OilRepository(db.oilCheckDao, db.oilReminderDao)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun insertVehicle(): Long =
        db.vehicleDao().upsert(
            VehicleEntity(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
        )

    @Test
    fun recordCheck_streamsNewestFirst_latestPicksTheNewest() {
        runTest {
            vehicleId = insertVehicle()
            repository.recordCheck(OilCheckParams(vehicleId, 20_100, odometerKm = 131_000, levelPercent = 95))
            repository.recordCheck(OilCheckParams(vehicleId, 20_142, odometerKm = 134_100, levelPercent = 80))

            val checks = repository.observeOverviewForVehicle(vehicleId).first().checks
            assertEquals(listOf(20_142L, 20_100L), checks.map { it.epochDay })
            assertEquals(listOf(80, 95), checks.map { it.levelPercent })
            assertEquals(20_142L, repository.latestCheckForVehicle(vehicleId)?.epochDay)
        }
    }

    @Test
    fun reminderInterval_upsertsObserves_andNullDeletesTheRow() {
        runTest {
            vehicleId = insertVehicle()

            // No row yet: the overview reports "off".
            assertNull(repository.observeOverviewForVehicle(vehicleId).first().reminderIntervalDays)

            repository.setReminderInterval(vehicleId, 14)
            assertEquals(14, repository.observeOverviewForVehicle(vehicleId).first().reminderIntervalDays)

            repository.setReminderInterval(vehicleId, 30)
            assertEquals(30, repository.reminderForVehicle(vehicleId)?.intervalDays)

            repository.setReminderInterval(vehicleId, null)
            assertTrue(repository.getAllReminders().isEmpty())
            assertNull(repository.observeOverviewForVehicle(vehicleId).first().reminderIntervalDays)
        }
    }

    @Test
    fun reminderIntervalKm_persists_clears_andRidesOnTheDaysReminder() {
        runTest {
            vehicleId = insertVehicle()

            // With the reminder off there is no config row to extend: the km
            // interval never runs on its own, so the write is a no-op.
            repository.setReminderIntervalKm(vehicleId, 10_000)
            assertNull(repository.reminderForVehicle(vehicleId))

            // Reminder on, km configured: both stream through the overview.
            repository.setReminderInterval(vehicleId, 14)
            repository.setReminderIntervalKm(vehicleId, 10_000)
            val overview = repository.observeOverviewForVehicle(vehicleId).first()
            assertEquals(14, overview.reminderIntervalDays)
            assertEquals(10_000, overview.reminderIntervalKm)

            // Changing the days keeps the km interval untouched.
            repository.setReminderInterval(vehicleId, 30)
            assertEquals(30, repository.reminderForVehicle(vehicleId)?.intervalDays)
            assertEquals(10_000, repository.reminderForVehicle(vehicleId)?.intervalKm)

            // Clearing the km interval leaves the days cadence running.
            repository.setReminderIntervalKm(vehicleId, null)
            assertEquals(30, repository.reminderForVehicle(vehicleId)?.intervalDays)
            assertNull(repository.reminderForVehicle(vehicleId)?.intervalKm)

            // Turning the reminder off takes the km interval with it.
            repository.setReminderIntervalKm(vehicleId, 15_000)
            repository.setReminderInterval(vehicleId, null)
            assertTrue(repository.getAllReminders().isEmpty())
        }
    }

    @Test
    fun recordCheck_rejectsLevelsOutsideTheDipstickSpan() {
        runTest {
            vehicleId = insertVehicle()
            val tooMuch = runCatching { repository.recordCheck(OilCheckParams(vehicleId, 20_100, levelPercent = 101)) }
            val tooLittle = runCatching { repository.recordCheck(OilCheckParams(vehicleId, 20_100, levelPercent = -1)) }
            assertTrue(tooMuch.isFailure)
            assertTrue(tooLittle.isFailure)
            assertTrue(repository.getAllChecks().isEmpty())
        }
    }

    @Test
    fun deleteCheck_dropsExactlyThatRow_andLatestRewinds() {
        runTest {
            vehicleId = insertVehicle()
            repository.recordCheck(OilCheckParams(vehicleId, 20_100, odometerKm = 131_000, levelPercent = 95))
            val doomed = repository.latestCheckForVehicle(vehicleId)!!
            repository.recordCheck(OilCheckParams(vehicleId, 20_142, odometerKm = 134_100, levelPercent = 80))

            repository.deleteCheck(doomed.id)

            val checks = repository.observeOverviewForVehicle(vehicleId).first().checks
            assertEquals(listOf(20_142L), checks.map { it.epochDay })
            // The countdown now starts from the surviving check.
            assertEquals(20_142L, repository.latestCheckForVehicle(vehicleId)?.epochDay)

            // Deleting the LAST check leaves an empty history.
            repository.deleteCheck(checks.first().id)
            assertTrue(
                repository
                    .observeOverviewForVehicle(vehicleId)
                    .first()
                    .checks
                    .isEmpty(),
            )
            assertEquals(null, repository.latestCheckForVehicle(vehicleId))
        }
    }
}
