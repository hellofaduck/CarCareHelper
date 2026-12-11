package com.carcarehelper.app.data.db

import androidx.room.Room
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.repository.TireSetEventParams
import com.carcarehelper.app.data.repository.TireSetParams
import com.carcarehelper.app.data.repository.TireSetRepository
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

/**
 * Editing a stored set through [TireSetRepository.save]: identity fields and
 * notes change, the row's install/removal points ride along unchanged, and —
 * with no [TireSetParams.history] — the recorded tire_set_events of the set
 * stay exactly as they were.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TireSetEditTest {
    private lateinit var database: CarCareDatabase
    private lateinit var tireSetRepository: TireSetRepository
    private var vehicleId = 0L

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CarCareDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao())
        runTest {
            vehicleId =
                database.vehicleDao().upsert(
                    VehicleEntity(
                        name = "Daily",
                        make = "Toyota",
                        model = "Corolla",
                        createdAtEpochDay = 20_000,
                    ),
                )
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun edit_updatesIdentityAndNotes_andKeepsLifecyclePointsAndHistory() =
        runTest {
            val setId =
                tireSetRepository.save(
                    TireSetParams(
                        vehicleId = vehicleId,
                        brand = "Nokian",
                        season = TireSeason.WINTER,
                        status = TireSetStatus.INSTALLED,
                        installedEpochDay = 19_900,
                        installedKm = 100_000,
                        notes = "old note",
                        history = ONE_SEASON,
                    ),
                )

            // The edit the dialog saves: identity + notes, the lifecycle fields
            // of the stored row, and no history — events must survive as-is.
            tireSetRepository.save(
                TireSetParams(
                    id = setId,
                    vehicleId = vehicleId,
                    brand = "Nokian",
                    model = "Hakkapeliitta R3 SUV",
                    size = "205/55 R16",
                    season = TireSeason.WINTER,
                    status = TireSetStatus.INSTALLED,
                    installedEpochDay = 19_900,
                    installedKm = 100_000,
                    notes = "Studs worn on the front axle",
                ),
            )

            val edited = tireSetRepository.getById(setId) ?: error("set gone")
            assertEquals("Hakkapeliitta R3 SUV", edited.model)
            assertEquals("205/55 R16", edited.size)
            assertEquals("Studs worn on the front axle", edited.notes)
            assertEquals(19_900L, edited.installedEpochDay)
            assertEquals(100_000, edited.installedKm)
            assertNull(edited.removedEpochDay)
            assertNull(edited.removedKm)
            assertEquals(TireSetStatus.INSTALLED, edited.status)
            assertEquals(ONE_SEASON, historyOf(setId))
        }

    @Test
    fun edit_notesRoundTrip_includingClearingToNull() =
        runTest {
            val setId =
                tireSetRepository.save(
                    TireSetParams(
                        vehicleId = vehicleId,
                        brand = "Michelin",
                        season = TireSeason.SUMMER,
                        status = TireSetStatus.AWAITING,
                        notes = "Purchased 2023",
                    ),
                )

            editNotes(setId, "Purchased 2023, second season")
            assertEquals("Purchased 2023, second season", tireSetRepository.getById(setId)?.notes)

            // The dialog trims blank input to null before saving (the repository
            // stores what it is given, empty string included).
            editNotes(setId, null)
            assertNull(tireSetRepository.getById(setId)?.notes)

            editNotes(setId, "Regrooved before storage")
            assertEquals("Regrooved before storage", tireSetRepository.getById(setId)?.notes)
        }

    @Test
    fun edit_ofARetiredSet_keepsItsRemovalPointAndHistory() =
        runTest {
            val setId =
                tireSetRepository.save(
                    TireSetParams(
                        vehicleId = vehicleId,
                        brand = "Kama",
                        season = TireSeason.SUMMER,
                        status = TireSetStatus.RETIRED,
                        installedEpochDay = 18_000,
                        installedKm = 40_000,
                        removedEpochDay = 19_200,
                        removedKm = 61_000,
                        history = ONE_SEASON,
                    ),
                )

            tireSetRepository.save(
                TireSetParams(
                    id = setId,
                    vehicleId = vehicleId,
                    brand = "Kama",
                    model = "Euro 236",
                    season = TireSeason.SUMMER,
                    status = TireSetStatus.RETIRED,
                    installedEpochDay = 18_000,
                    installedKm = 40_000,
                    removedEpochDay = 19_200,
                    removedKm = 61_000,
                    notes = "Written off, kept in the garage",
                ),
            )

            val edited = tireSetRepository.getById(setId) ?: error("set gone")
            assertEquals(19_200L, edited.removedEpochDay)
            assertEquals(61_000, edited.removedKm)
            assertEquals("Written off, kept in the garage", edited.notes)
            assertEquals(ONE_SEASON, historyOf(setId))
        }

    private suspend fun editNotes(
        setId: Long,
        notes: String?,
    ) {
        val current = tireSetRepository.getById(setId) ?: error("set gone")
        tireSetRepository.save(
            TireSetParams(
                id = current.id,
                vehicleId = current.vehicleId,
                brand = current.brand,
                model = current.model,
                size = current.size,
                season = current.season,
                status = current.status,
                installedEpochDay = current.installedEpochDay,
                installedKm = current.installedKm,
                removedEpochDay = current.removedEpochDay,
                removedKm = current.removedKm,
                notes = notes,
            ),
        )
    }

    private suspend fun historyOf(setId: Long): List<TireSetEventParams> =
        database.tireSetEventDao().getForTireSet(setId).map { event ->
            TireSetEventParams(epochDay = event.epochDay, installed = event.installed, km = event.km)
        }

    private companion object {
        /** One closed season of an invented set. */
        val ONE_SEASON =
            listOf(
                TireSetEventParams(epochDay = 19_900, installed = true, km = 100_000),
                TireSetEventParams(epochDay = 20_100, installed = false, km = 131_000),
            )
    }
}
