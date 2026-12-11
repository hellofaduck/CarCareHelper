package com.carcarehelper.app.data.db

import androidx.room.Room
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationItemKind
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.repository.MaintenanceRepository
import com.carcarehelper.app.data.repository.OperationItemParams
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.PartRepository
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
 * The «ТО» save behavior end to end over in-memory Room: saving an operation
 * with isMaintenance = true restarts the wear baseline (install point) of the
 * routine (isRoutineService) parts that are still ACTIVE on THAT vehicle, and
 * touches nothing else. Plain saves leave every part alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceResetTest {
    private lateinit var db: CarCareDatabase
    private lateinit var operationRepository: OperationRepository
    private lateinit var maintenanceRepository: MaintenanceRepository
    private lateinit var partRepository: PartRepository
    private var vehicleA: Long = 0L
    private var vehicleB: Long = 0L

    @Before
    fun setUp() {
        db =
            Room
                .inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    CarCareDatabase::class.java,
                ).allowMainThreadQueries()
                .build()
        operationRepository = OperationRepository(db.operationDao())
        maintenanceRepository = MaintenanceRepository(db.maintenanceDao)
        partRepository = PartRepository(db.partDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun maintenanceSave_resetsOnlyRoutineActivePartsOfThatVehicle() {
        runTest {
            seedVehicles()
            val routine =
                seedPart(
                    vehicleId = vehicleA,
                    name = "Engine oil",
                    seed =
                        PartSeed(
                            isRoutineService = true,
                            status = PartStatus.ACTIVE,
                            installedEpochDay = 19_000L,
                            installedKm = 90_000,
                        ),
                )
            val plain =
                seedPart(
                    vehicleId = vehicleA,
                    name = "Brake pads",
                    seed =
                        PartSeed(
                            isRoutineService = false,
                            status = PartStatus.ACTIVE,
                            installedEpochDay = 18_000L,
                            installedKm = 80_000,
                        ),
                )
            val replacedRoutine =
                seedPart(
                    vehicleId = vehicleA,
                    name = "Old oil",
                    seed =
                        PartSeed(
                            isRoutineService = true,
                            status = PartStatus.REPLACED,
                            installedEpochDay = 17_000L,
                            installedKm = 70_000,
                            removedEpochDay = 19_500L,
                            removedKm = 95_000,
                        ),
                )
            val otherVehicle =
                seedPart(
                    vehicleId = vehicleB,
                    name = "Other oil",
                    seed =
                        PartSeed(
                            isRoutineService = true,
                            status = PartStatus.ACTIVE,
                            installedEpochDay = 16_000L,
                            installedKm = 60_000,
                        ),
                )

            maintenanceRepository.saveMaintenance(
                OperationParams(
                    vehicleId = vehicleA,
                    epochDay = 20_000,
                    odometerKm = 120_000,
                    category = OperationCategory.MAINTENANCE,
                    title = "ТО-4",
                    isMaintenance = true,
                ),
            )

            // The routine ACTIVE part restarts from the event's date/odometer…
            val reset = partRepository.getById(routine) ?: error("part gone")
            assertEquals(20_000L, reset.installedEpochDay)
            assertEquals(120_000, reset.installedKm)
            assertEquals(PartStatus.ACTIVE, reset.status)
            // …while every other part keeps its baseline: no routine flag, not
            // ACTIVE (history stays history), or a routine part of another car.
            assertEquals(18_000L to 80_000, baselineOf(plain))
            assertEquals(17_000L to 70_000, baselineOf(replacedRoutine))
            assertEquals(16_000L to 60_000, baselineOf(otherVehicle))
        }
    }

    @Test
    fun maintenanceSave_withoutOdometer_resetsDayAndClearsKmBaseline() {
        runTest {
            seedVehicles()
            val routine =
                seedPart(
                    vehicleId = vehicleA,
                    name = "Engine oil",
                    seed =
                        PartSeed(
                            isRoutineService = true,
                            status = PartStatus.ACTIVE,
                            installedEpochDay = 19_000L,
                            installedKm = 90_000,
                        ),
                )

            maintenanceRepository.saveMaintenance(
                OperationParams(
                    vehicleId = vehicleA,
                    epochDay = 20_100,
                    odometerKm = null,
                    category = OperationCategory.MAINTENANCE,
                    title = "ТО",
                    isMaintenance = true,
                ),
            )

            // The event's odometer is unknown, so the km baseline resets to
            // null (distance wear goes untracked until the next reading).
            val part = partRepository.getById(routine) ?: error("part gone")
            assertEquals(20_100L, part.installedEpochDay)
            assertNull(part.installedKm)
        }
    }

    @Test
    fun plainSave_leavesEveryBaselineUntouched() {
        runTest {
            seedVehicles()
            val routine =
                seedPart(
                    vehicleId = vehicleA,
                    name = "Engine oil",
                    seed =
                        PartSeed(
                            isRoutineService = true,
                            status = PartStatus.ACTIVE,
                            installedEpochDay = 19_000L,
                            installedKm = 90_000,
                        ),
                )

            val id =
                operationRepository.save(
                    OperationParams(
                        vehicleId = vehicleA,
                        epochDay = 20_000,
                        odometerKm = 120_000,
                        category = OperationCategory.REPAIR,
                        title = "Body repair",
                    ),
                )
            operationRepository.saveItems(id, emptyList())

            assertEquals(19_000L to 90_000, baselineOf(routine))
        }
    }

    @Test
    fun maintenanceSave_landsItemRowsUnderTheSavedId() {
        runTest {
            seedVehicles()
            seedPart(
                vehicleId = vehicleA,
                name = "Engine oil",
                seed =
                    PartSeed(
                        isRoutineService = true,
                        status = PartStatus.ACTIVE,
                        installedEpochDay = 19_000L,
                        installedKm = 90_000,
                    ),
            )

            val id =
                maintenanceRepository.saveMaintenance(
                    OperationParams(
                        vehicleId = vehicleA,
                        epochDay = 20_000,
                        odometerKm = 120_000,
                        category = OperationCategory.MAINTENANCE,
                        title = "ТО-4",
                        isMaintenance = true,
                        items =
                            listOf(
                                OperationItemParams(
                                    kind = OperationItemKind.WORK,
                                    name = "Замена масла",
                                    cost = 4_000,
                                    sortOrder = 0,
                                ),
                            ),
                    ),
                )
            assertTrue(id != 0L)

            val items = operationRepository.getItemsForOperation(id)
            assertEquals(1, items.size)
            assertEquals(id, items.single().operationId)
            assertEquals("Замена масла", items.single().name)
        }
    }

    private suspend fun seedVehicles() {
        vehicleA =
            db.vehicleDao().upsert(
                VehicleEntity(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
            )
        vehicleB =
            db.vehicleDao().upsert(
                VehicleEntity(name = "Weekend", make = "Mazda", model = "CX-5", createdAtEpochDay = 20_000),
            )
    }

/** The varying fields of a seeded part, bundled to keep [seedPart] within the parameter budget. */
    private data class PartSeed(
        val isRoutineService: Boolean = false,
        val status: PartStatus = PartStatus.ACTIVE,
        val installedEpochDay: Long,
        val installedKm: Int? = null,
        val removedEpochDay: Long? = null,
        val removedKm: Int? = null,
    )

    private suspend fun seedPart(
        vehicleId: Long,
        name: String,
        seed: PartSeed,
    ): Long =
        partRepository.save(
            PartParams(
                vehicleId = vehicleId,
                name = name,
                installedEpochDay = seed.installedEpochDay,
                installedKm = seed.installedKm,
                status = seed.status,
                removedEpochDay = seed.removedEpochDay,
                removedKm = seed.removedKm,
                isRoutineService = seed.isRoutineService,
            ),
        )

    /** The install point of the part, as an epochDay-to-km pair. */
    private suspend fun baselineOf(id: Long): Pair<Long, Int?> {
        val part = partRepository.getById(id) ?: error("part gone")
        return part.installedEpochDay to part.installedKm
    }
}
