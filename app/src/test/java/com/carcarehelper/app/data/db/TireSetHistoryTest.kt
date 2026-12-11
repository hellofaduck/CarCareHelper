package com.carcarehelper.app.data.db

import androidx.room.Room
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.repository.TireSetEventParams
import com.carcarehelper.app.data.repository.TireSetParams
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A tire set's install/remove history: saved whole with the set (the import
 * passes every cycle of the source), appended to by the in-app swap and
 * retire, observed per car and removed together with its set.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TireSetHistoryTest {
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var tireSetRepository: TireSetRepository
    private var vehicleId = 0L

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CarCareDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
        tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao())
        runTest {
            vehicleId =
                vehicleRepository.save(
                    VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
                )
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun save_withHistory_storesEveryCycleInOrder() =
        runTest {
            val setId = saveSet(history = TWO_SEASONS)

            val history = database.tireSetEventDao().getForTireSet(setId)
            assertEquals(listOf(true, false, true, false), history.map { it.installed })
            assertEquals(listOf(19_000L, 19_180L, 19_540L, 19_720L), history.map { it.epochDay })
            assertEquals(listOf(30_000, 36_000, 45_000, 52_000), history.map { it.km })
        }

    @Test
    fun save_withANewHistory_replacesTheOldOne() =
        runTest {
            val setId = saveSet(history = TWO_SEASONS)

            saveSet(id = setId, history = listOf(TireSetEventParams(epochDay = 19_900, installed = true, km = 60_000)))

            assertEquals(listOf(19_900L), database.tireSetEventDao().getForTireSet(setId).map { it.epochDay })
        }

    @Test
    fun save_withoutHistory_leavesTheRecordedOneAlone() =
        runTest {
            val setId = saveSet(history = TWO_SEASONS)

            saveSet(id = setId)

            assertEquals(4, database.tireSetEventDao().getForTireSet(setId).size)
        }

    @Test
    fun recordInstallAndRemoval_appendToTheHistory() =
        runTest {
            val setId = saveSet()

            tireSetRepository.recordInstall(setId, epochDay = 20_100, odometerKm = 131_000)
            tireSetRepository.recordRemoval(
                setId,
                TireSetStatus.AWAITING,
                removedEpochDay = 20_280,
                removedKm = 139_000,
            )
            tireSetRepository.recordInstall(setId, epochDay = 20_460, odometerKm = 148_000)

            val history = database.tireSetEventDao().getForTireSet(setId)
            assertEquals(listOf(true, false, true), history.map { it.installed })
            assertEquals(listOf(131_000, 139_000, 148_000), history.map { it.km })
            // The row keeps describing the latest span only.
            val set = tireSetRepository.getById(setId) ?: error("set gone")
            assertEquals(20_460L, set.installedEpochDay)
            assertEquals(148_000, set.installedKm)
        }

    @Test
    fun recordRemoval_ofASetSavedWithoutHistory_writesItsInstallFirst() =
        runTest {
            // Mounted by a plain save: the install point lives on the row only.
            val setId = saveSet()

            tireSetRepository.recordRemoval(
                setId,
                TireSetStatus.AWAITING,
                removedEpochDay = 20_100,
                removedKm = 131_000,
            )

            // The span opens before it closes — its 31,000 km are not lost.
            val history = database.tireSetEventDao().getForTireSet(setId)
            assertEquals(listOf(true, false), history.map { it.installed })
            assertEquals(listOf(60_000, 131_000), history.map { it.km })
            assertEquals(19_900L, history.first().epochDay)
        }

    @Test
    fun recordRemoval_repeated_addsNoSecondInstall() =
        runTest {
            val setId = saveSet()
            tireSetRepository.recordRemoval(
                setId,
                TireSetStatus.AWAITING,
                removedEpochDay = 20_100,
                removedKm = 131_000,
            )

            // The row carries the removal now: nothing is mounted, so a
            // repeated call must not invent a fresh install from the old span.
            tireSetRepository.recordRemoval(setId, TireSetStatus.RETIRED, removedEpochDay = 20_100, removedKm = 131_000)

            assertEquals(
                listOf(true, false, false),
                database.tireSetEventDao().getForTireSet(setId).map { it.installed },
            )
        }

    @Test
    fun observeEventsForVehicle_returnsOnlyThatCarsEvents_chronologically() =
        runTest {
            val firstSet = saveSet(history = TWO_SEASONS)
            val otherCar =
                vehicleRepository.save(
                    VehicleParams(name = "Weekend", make = "Mazda", model = "MX-5", createdAtEpochDay = 20_000),
                )
            val otherSet =
                tireSetRepository.save(
                    TireSetParams(
                        vehicleId = otherCar,
                        brand = "Yokohama",
                        season = TireSeason.SUMMER,
                        status = TireSetStatus.INSTALLED,
                        installedEpochDay = 19_100,
                        installedKm = 10_000,
                        history = listOf(TireSetEventParams(epochDay = 19_100, installed = true, km = 10_000)),
                    ),
                )

            val events = tireSetRepository.observeEventsForVehicle(vehicleId).first()

            assertEquals(listOf(firstSet), events.map { it.tireSetId }.distinct())
            assertEquals(listOf(19_000L, 19_180L, 19_540L, 19_720L), events.map { it.epochDay })
            assertEquals(
                1,
                tireSetRepository.observeEventsForVehicle(otherCar).first().count { it.tireSetId == otherSet },
            )
        }

    private suspend fun saveSet(
        id: Long = 0L,
        history: List<TireSetEventParams>? = null,
    ): Long =
        tireSetRepository.save(
            TireSetParams(
                id = id,
                vehicleId = vehicleId,
                brand = "Nokian",
                season = TireSeason.WINTER,
                status = TireSetStatus.INSTALLED,
                installedEpochDay = 19_900,
                installedKm = 60_000,
                history = history,
            ),
        )

    private companion object {
        /** Two closed seasons of an invented set. */
        val TWO_SEASONS =
            listOf(
                TireSetEventParams(epochDay = 19_000, installed = true, km = 30_000),
                TireSetEventParams(epochDay = 19_180, installed = false, km = 36_000),
                TireSetEventParams(epochDay = 19_540, installed = true, km = 45_000),
                TireSetEventParams(epochDay = 19_720, installed = false, km = 52_000),
            )
    }
}
