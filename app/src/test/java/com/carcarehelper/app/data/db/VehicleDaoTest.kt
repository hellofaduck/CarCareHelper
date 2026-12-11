package com.carcarehelper.app.data.db

import androidx.room.Room
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** In-memory Room DAO tests on the JVM via Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VehicleDaoTest {
    private lateinit var db: CarCareDatabase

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

    @Test
    fun deleteVehicle_cascadesToOdometerEntriesAndOperations() {
        runTest {
            val vehicleId =
                db.vehicleDao().upsert(
                    VehicleEntity(
                        name = "Daily",
                        make = "Toyota",
                        model = "Corolla",
                        createdAtEpochDay = 20_000,
                    ),
                )

            db.odometerDao().insert(
                OdometerEntryEntity(vehicleId = vehicleId, epochDay = 20_010, km = 120_000),
            )
            db.operationDao().upsert(
                OperationEntity(
                    vehicleId = vehicleId,
                    epochDay = 20_020,
                    category = OperationCategory.MAINTENANCE,
                    title = "Oil change",
                ),
            )

            db.vehicleDao().deleteById(vehicleId)

            assertTrue(
                db
                    .odometerDao()
                    .observeAllForVehicle(vehicleId)
                    .first()
                    .isEmpty(),
            )
            assertTrue(
                db
                    .operationDao()
                    .observeAllForVehicle(vehicleId)
                    .first()
                    .isEmpty(),
            )
            assertTrue(db.vehicleDao().getById(vehicleId) == null)
        }
    }
}
