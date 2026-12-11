package com.carcarehelper.app.data.db

import androidx.room.Room
import com.carcarehelper.app.data.db.dao.OdometerDao
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OdometerDaoTest {
    private lateinit var db: CarCareDatabase
    private lateinit var dao: OdometerDao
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
        dao = db.odometerDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun insertVehicle(name: String): Long =
        db.vehicleDao().upsert(
            VehicleEntity(name = name, make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
        )

    @Test
    fun observeAllForVehicle_ordersNewestFirstHigherIdBreaksTies() {
        runTest {
            vehicleId = insertVehicle("Daily")
            val otherVehicleId = insertVehicle("Other")
            dao.insert(OdometerEntryEntity(vehicleId = vehicleId, epochDay = 100, km = 10_000))
            dao.insert(OdometerEntryEntity(vehicleId = vehicleId, epochDay = 102, km = 10_500))
            dao.insert(OdometerEntryEntity(vehicleId = vehicleId, epochDay = 102, km = 10_600))
            dao.insert(OdometerEntryEntity(vehicleId = otherVehicleId, epochDay = 103, km = 99_999))

            val entries = dao.observeAllForVehicle(vehicleId).first()

            assertEquals(
                listOf(102L to 10_600, 102L to 10_500, 100L to 10_000),
                entries.map { it.epochDay to it.km },
            )
        }
    }

    @Test
    fun latestEntryForVehicle_picksHighestEpochDayThenHighestId() {
        runTest {
            vehicleId = insertVehicle("Daily")
            dao.insert(OdometerEntryEntity(vehicleId = vehicleId, epochDay = 100, km = 10_000))
            dao.insert(OdometerEntryEntity(vehicleId = vehicleId, epochDay = 102, km = 10_500))
            dao.insert(OdometerEntryEntity(vehicleId = vehicleId, epochDay = 102, km = 10_600))

            val latest = dao.latestEntryForVehicle(vehicleId)

            assertEquals(10_600, latest?.km)
            assertNull(dao.latestEntryForVehicle(insertVehicle("Empty")))
        }
    }

    @Test
    fun entriesBetween_returnsOnlyReadingsInsideKmRange() {
        runTest {
            vehicleId = insertVehicle("Daily")
            dao.insert(OdometerEntryEntity(vehicleId = vehicleId, epochDay = 99, km = 9_800))
            dao.insert(OdometerEntryEntity(vehicleId = vehicleId, epochDay = 100, km = 10_000))
            dao.insert(OdometerEntryEntity(vehicleId = vehicleId, epochDay = 102, km = 10_500))
            dao.insert(OdometerEntryEntity(vehicleId = vehicleId, epochDay = 102, km = 10_600))

            val between = dao.entriesBetween(vehicleId, fromKm = 10_000, toKm = 10_500)

            assertEquals(listOf(10_000, 10_500), between.map { it.km })
        }
    }
}
