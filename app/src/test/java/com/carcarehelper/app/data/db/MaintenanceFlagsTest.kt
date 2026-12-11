package com.carcarehelper.app.data.db

import androidx.room.Room
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.VehicleEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Round-trip of the two v7 flags through their DAOs (in-memory Room): the
 * «часть ТО» marker on consumables (parts.isRoutineService) and the «ТО»
 * event type on operations (operations.isMaintenance).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceFlagsTest {
    private lateinit var db: CarCareDatabase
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
    fun partDao_roundTripsRoutineServiceFlag() {
        runTest {
            vehicleId = insertVehicle()

            val routineId =
                db.partDao().upsert(
                    part(name = "Engine oil", isRoutineService = true),
                )
            val plainId =
                db.partDao().upsert(
                    part(name = "Brake pads", isRoutineService = false),
                )

            assertTrue(db.partDao().getById(routineId)?.isRoutineService == true)
            assertFalse(db.partDao().getById(plainId)?.isRoutineService == true)

            // The flag is editable: an upsert over the same row clears it.
            db.partDao().upsert(part(name = "Engine oil", isRoutineService = false).copy(id = routineId))
            assertFalse(db.partDao().getById(routineId)?.isRoutineService == true)
        }
    }

    @Test
    fun operationDao_roundTripsMaintenanceFlag() {
        runTest {
            vehicleId = insertVehicle()

            val toId =
                db.operationDao().upsert(
                    operation(title = "ТО-4", isMaintenance = true),
                )
            val repairId =
                db.operationDao().upsert(
                    operation(title = "Body repair", isMaintenance = false),
                )

            assertTrue(db.operationDao().getById(toId)?.isMaintenance == true)
            assertFalse(db.operationDao().getById(repairId)?.isMaintenance == true)

            // Editing clears the flag the same way.
            db.operationDao().upsert(operation(title = "ТО-4", isMaintenance = false).copy(id = toId))
            assertFalse(db.operationDao().getById(toId)?.isMaintenance == true)
        }
    }

    private fun part(
        name: String,
        isRoutineService: Boolean,
    ) = PartEntity(
        vehicleId = vehicleId,
        name = name,
        installedEpochDay = 19_000,
        installedKm = 90_000,
        intervalKm = 10_000,
        status = PartStatus.ACTIVE,
        isRoutineService = isRoutineService,
    )

    private fun operation(
        title: String,
        isMaintenance: Boolean,
    ) = OperationEntity(
        vehicleId = vehicleId,
        epochDay = 20_000,
        category = OperationCategory.MAINTENANCE,
        title = title,
        isMaintenance = isMaintenance,
    )
}
