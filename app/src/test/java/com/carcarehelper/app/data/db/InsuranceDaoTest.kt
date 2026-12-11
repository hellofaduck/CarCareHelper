package com.carcarehelper.app.data.db

import androidx.room.Room
import com.carcarehelper.app.data.db.dao.InsuranceDao
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.InsuranceType
import com.carcarehelper.app.data.db.entity.VehicleEntity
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InsuranceDaoTest {
    private lateinit var db: CarCareDatabase
    private lateinit var dao: InsuranceDao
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
        dao = db.insuranceDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun insertVehicle(): Long =
        db.vehicleDao().upsert(
            VehicleEntity(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
        )

    private fun policy(endEpochDay: Long) =
        InsuranceEntity(
            vehicleId = vehicleId,
            type = InsuranceType.OSAGO,
            insurer = "Ingosstrakh",
            startEpochDay = endEpochDay - 365,
            endEpochDay = endEpochDay,
            cost = 8_500L,
        )

    @Test
    fun observeForVehicle_ordersByEndEpochDayAscending() {
        runTest {
            vehicleId = insertVehicle()
            dao.upsert(policy(endEpochDay = 20_300))
            dao.upsert(policy(endEpochDay = 20_100))
            dao.upsert(policy(endEpochDay = 20_200))

            val ends = dao.observeForVehicle(vehicleId).first().map { it.endEpochDay }

            assertEquals(listOf(20_100L, 20_200L, 20_300L), ends)
        }
    }

    @Test
    fun getById_and_deleteById() {
        runTest {
            vehicleId = insertVehicle()
            val id = dao.upsert(policy(endEpochDay = 20_300))

            assertEquals(InsuranceType.OSAGO, dao.getById(id)?.type)

            dao.deleteById(id)

            assertNull(dao.getById(id))
            assertTrue(dao.observeForVehicle(vehicleId).first().isEmpty())
        }
    }
}
