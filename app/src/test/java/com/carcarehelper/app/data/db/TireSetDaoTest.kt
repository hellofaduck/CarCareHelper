package com.carcarehelper.app.data.db

import androidx.room.Room
import com.carcarehelper.app.data.db.dao.TireSetDao
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.db.entity.VehicleEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TireSetDaoTest {
    private lateinit var db: CarCareDatabase
    private lateinit var dao: TireSetDao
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
        dao = db.tireSetDao()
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
    fun getInstalledForVehicle_returnsOnlyInstalledSets() {
        runTest {
            vehicleId = insertVehicle()
            val installedId =
                dao.upsert(
                    TireSetEntity(
                        vehicleId = vehicleId,
                        brand = "Nokian",
                        season = TireSeason.WINTER,
                        status = TireSetStatus.INSTALLED,
                        installedEpochDay = 20_000,
                    ),
                )
            dao.upsert(
                TireSetEntity(
                    vehicleId = vehicleId,
                    brand = "Michelin",
                    season = TireSeason.SUMMER,
                    status = TireSetStatus.AWAITING,
                ),
            )

            val installed = dao.getInstalledForVehicle(vehicleId)

            assertEquals(listOf(installedId), installed.map { it.id })
        }
    }

    @Test
    fun setStatus_updatesPersistedStatus() {
        runTest {
            vehicleId = insertVehicle()
            val id =
                dao.upsert(
                    TireSetEntity(
                        vehicleId = vehicleId,
                        brand = "Nokian",
                        season = TireSeason.WINTER,
                        status = TireSetStatus.INSTALLED,
                        installedEpochDay = 20_000,
                    ),
                )

            dao.setStatus(id, TireSetStatus.RETIRED)

            assertEquals(TireSetStatus.RETIRED, dao.getById(id)?.status)
            assertTrue(dao.getInstalledForVehicle(vehicleId).isEmpty())
        }
    }

    @Test
    fun setStatusAndRemoval_persistsStatusAndRemovalPoint() {
        runTest {
            vehicleId = insertVehicle()
            val id =
                dao.upsert(
                    TireSetEntity(
                        vehicleId = vehicleId,
                        brand = "Nokian",
                        season = TireSeason.WINTER,
                        status = TireSetStatus.INSTALLED,
                        installedEpochDay = 20_000,
                        installedKm = 100_000,
                    ),
                )

            dao.setStatusAndRemoval(id, TireSetStatus.AWAITING, 20_500, 131_000)

            val swapped = dao.getById(id)
            assertEquals(TireSetStatus.AWAITING, swapped?.status)
            assertEquals(20_500L, swapped?.removedEpochDay)
            assertEquals(131_000, swapped?.removedKm)
        }
    }
}
