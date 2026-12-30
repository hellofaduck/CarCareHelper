package com.carcarehelper.app.data.db

import androidx.room.Room
import com.carcarehelper.app.data.db.dao.TodoItemDao
import com.carcarehelper.app.data.db.entity.TodoItemEntity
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
class TodoItemDaoTest {
    private lateinit var db: CarCareDatabase
    private lateinit var dao: TodoItemDao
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
        dao = db.todoItemDao
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun insertVehicle(): Long =
        db.vehicleDao().upsert(
            VehicleEntity(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
        )

    private fun todo(
        title: String,
        createdAtEpochDay: Long = 20_000,
    ) = TodoItemEntity(
        vehicleId = vehicleId,
        title = title,
        createdAtEpochDay = createdAtEpochDay,
    )

    @Test
    fun activeAndArchivedListsSplitAndOrder() {
        runTest {
            vehicleId = insertVehicle()
            val first = dao.upsert(todo("Wash the car"))
            val second = dao.upsert(todo(title = "Order filters", createdAtEpochDay = 20_001))
            dao.upsert(todo("Still open"))

            dao.setCompletedAt(first, 20_100)
            dao.setCompletedAt(second, 20_101)

            val active = dao.observeActiveForVehicle(vehicleId).first()
            assertEquals(listOf("Still open"), active.map { it.title })

            val archived = dao.observeArchivedForVehicle(vehicleId).first()
            assertEquals(listOf("Order filters", "Wash the car"), archived.map { it.title })
            assertEquals(listOf(20_101L, 20_100L), archived.map { it.completedAtEpochDay })
        }
    }

    @Test
    fun setCompletedAt_archivesAndUnarchives() {
        runTest {
            vehicleId = insertVehicle()
            val id = dao.upsert(todo("Check oil"))
            assertEquals(listOf("Check oil"), dao.observeActiveForVehicle(vehicleId).first().map { it.title })

            dao.setCompletedAt(id, 20_050)
            assertTrue(dao.observeActiveForVehicle(vehicleId).first().isEmpty())
            val archived = dao.observeArchivedForVehicle(vehicleId).first().single()
            assertEquals(20_050L, archived.completedAtEpochDay)

            dao.setCompletedAt(id, null)
            assertTrue(dao.observeArchivedForVehicle(vehicleId).first().isEmpty())
            val reactivated = dao.observeActiveForVehicle(vehicleId).first().single()
            assertNull(reactivated.completedAtEpochDay)
        }
    }

    @Test
    fun deleteById_removesRow() {
        runTest {
            vehicleId = insertVehicle()
            val id = dao.upsert(todo("Temporary"))
            dao.deleteById(id)

            assertTrue(dao.observeActiveForVehicle(vehicleId).first().isEmpty())
            assertTrue(dao.observeArchivedForVehicle(vehicleId).first().isEmpty())
        }
    }

    @Test
    fun deletingVehicle_cascadesToItsTodos_only() {
        runTest {
            vehicleId = insertVehicle()
            val otherVehicleId =
                db.vehicleDao().upsert(
                    VehicleEntity(name = "Second", make = "Mazda", model = "3", createdAtEpochDay = 20_000),
                )
            dao.upsert(todo("Mine 1"))
            dao.upsert(todo("Mine 2"))
            dao.upsert(TodoItemEntity(vehicleId = otherVehicleId, title = "Theirs", createdAtEpochDay = 20_000))

            db.vehicleDao().deleteById(vehicleId)

            assertTrue(dao.observeActiveForVehicle(vehicleId).first().isEmpty())
            val surviving = dao.observeActiveForVehicle(otherVehicleId).first()
            assertEquals(listOf("Theirs"), surviving.map { it.title })
        }
    }
}
