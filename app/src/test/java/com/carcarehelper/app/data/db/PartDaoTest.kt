package com.carcarehelper.app.data.db

import androidx.room.Room
import com.carcarehelper.app.data.db.dao.PartDao
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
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
class PartDaoTest {
    private lateinit var db: CarCareDatabase
    private lateinit var dao: PartDao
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
        dao = db.partDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun insertVehicle(): Long =
        db.vehicleDao().upsert(
            VehicleEntity(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
        )

    private fun part(
        name: String,
        status: PartStatus,
    ) = PartEntity(
        vehicleId = vehicleId,
        name = name,
        tag = "engine",
        installedEpochDay = 20_000,
        intervalKm = 7_000,
        intervalMonths = 12,
        status = status,
    )

    @Test
    fun observeActiveForVehicle_returnsOnlyActiveParts() {
        runTest {
            vehicleId = insertVehicle()
            dao.upsert(part(name = "Engine oil", status = PartStatus.ACTIVE))
            dao.upsert(part(name = "Cabin filter", status = PartStatus.ACTIVE))
            dao.upsert(part(name = "Old oil", status = PartStatus.REPLACED))
            dao.upsert(part(name = "Removed battery", status = PartStatus.REMOVED))

            val active = dao.observeActiveForVehicle(vehicleId).first()

            assertEquals(listOf("Engine oil", "Cabin filter"), active.map { it.name })
        }
    }

    @Test
    fun markStatus_updatesPartAndItLeavesActiveList() {
        runTest {
            vehicleId = insertVehicle()
            val id = dao.upsert(part(name = "Engine oil", status = PartStatus.ACTIVE))

            dao.markStatus(id, PartStatus.REPLACED)

            assertEquals(PartStatus.REPLACED, dao.getById(id)?.status)
            assertTrue(dao.observeActiveForVehicle(vehicleId).first().isEmpty())
        }
    }

    @Test
    fun observeAllForVehicle_returnsEveryStatus_deleteByIdRemovesRow() {
        runTest {
            vehicleId = insertVehicle()
            val activeId = dao.upsert(part(name = "Engine oil", status = PartStatus.ACTIVE))
            val replacedId = dao.upsert(part(name = "Old oil", status = PartStatus.REPLACED))

            assertEquals(
                listOf("Engine oil", "Old oil"),
                dao.observeAllForVehicle(vehicleId).first().map { it.name },
            )

            dao.deleteById(replacedId)

            assertEquals(listOf(activeId), dao.observeAllForVehicle(vehicleId).first().map { it.id })
        }
    }

    @Test
    fun markServiced_movesTheInstallPoint_rowStaysActive() {
        runTest {
            vehicleId = insertVehicle()
            val id = dao.upsert(part(name = "Engine oil", status = PartStatus.ACTIVE))

            dao.markServiced(id, installedEpochDay = 20_500, installedKm = 128_000)

            // «Сбросить износ»: only the install point moves — same row, same status.
            val serviced = dao.getById(id) ?: error("part gone")
            assertEquals(20_500L, serviced.installedEpochDay)
            assertEquals(128_000, serviced.installedKm)
            assertEquals(PartStatus.ACTIVE, serviced.status)
            assertNull(serviced.removedEpochDay)
            assertEquals(listOf("Engine oil"), dao.observeAllForVehicle(vehicleId).first().map { it.name })
        }
    }
}
