package com.carcarehelper.app.data.importing

import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.InsuranceType
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationItemKind
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleRepository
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
import java.time.LocalDate

/**
 * End-to-end MyCar JSON import against an in-memory Room database: real
 * parser + mapper + repositories, exactly what the Settings screen runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MyCarImporterTest {
    private val createdAt = 20_000L

    private lateinit var database: CarCareDatabase
    private lateinit var importer: MyCarImporter

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CarCareDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        importer =
            MyCarImporter(
                repositories =
                    MyCarImportRepositories(
                        vehicleRepository = VehicleRepository(database.vehicleDao()),
                        odometerRepository = OdometerRepository(database.odometerDao()),
                        operationRepository = OperationRepository(database.operationDao()),
                        partRepository = PartRepository(database.partDao()),
                        tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao()),
                        insuranceRepository = InsuranceRepository(database.insuranceDao()),
                        plannedMaintenanceRepository = PlannedMaintenanceRepository(database.plannedMaintenanceDao()),
                    ),
            )
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun fixtureBytes(): ByteArray =
        javaClass.classLoader.getResourceAsStream("import/mycar-anonymized.json")?.readBytes()
            ?: error("fixture import/mycar-anonymized.json not on the test classpath")

    private fun epochDay(date: String): Long = LocalDate.parse(date).toEpochDay()

    @Test
    fun fixture_importsEverything_withExpectedCounts() =
        runTest {
            val summary = importer.import(fixtureBytes(), createdAtEpochDay = createdAt)

            assertTrue("expected no errors, got ${summary.errors}", summary.errors.isEmpty())
            assertEquals(1, summary.vehicles)
            // 2 source operations + 2 tire swaps synthesized from the sets'
            // install history (one per install point in the fixture).
            assertEquals(4, summary.operations)
            assertEquals(3, summary.operationItems)
            assertEquals(2, summary.odometerEntries)
            assertEquals(2, summary.parts)
            assertEquals(2, summary.tireSets)
            assertEquals(1, summary.insurances)
            assertEquals(1, summary.plannedItems)
            assertEquals(1, summary.skippedFuel)
            // Undated osago field + the single Notes entry.
            assertEquals(2, summary.skippedOther)

            val vehicle = database.vehicleDao().getAll().single()
            assertEquals("", vehicle.name)
            assertEquals("Volgoda Sigma 2.4", vehicle.displayName)
            assertEquals("Volgoda", vehicle.make)
            assertEquals("Sigma 2.4", vehicle.model)
            assertEquals(2018, vehicle.year)
            assertEquals("X0S1GM4A2018F1CT10", vehicle.vin)
            assertEquals("77АБ123456", vehicle.stsNumber)
            assertEquals(createdAt, vehicle.createdAtEpochDay)

            val odometerKms =
                database
                    .odometerDao()
                    .getAll()
                    .map { it.km }
                    .sorted()
            assertEquals(listOf(39100, 43730), odometerKms)
            assertTrue(database.odometerDao().getAll().all { it.vehicleId == vehicle.id })

            val service =
                database.operationDao().getAll().first { it.title == "Четвёртое ТО" }
            assertEquals(OperationCategory.MAINTENANCE, service.category)
            assertEquals(epochDay("2026-06-08"), service.epochDay)
            assertEquals(38950, service.odometerKm)
            assertEquals(1200L, service.partsCost)
            assertEquals(8400L, service.laborCost)
            assertEquals(18400L, service.totalCost)
            assertEquals("Сервис Фикция, г. Волжск", service.place)
            assertNull(service.details)
            val items = database.operationDao().getItemsForOperation(service.id)
            assertEquals(
                listOf(OperationItemKind.WORK, OperationItemKind.WORK, OperationItemKind.PART),
                items.sortedBy { it.sortOrder }.map { it.kind },
            )
            assertEquals(listOf(6000L, 2400L, 1200L), items.sortedBy { it.sortOrder }.map { it.cost })

            val expense =
                database.operationDao().getAll().first { it.title == "Мойка и химчистка" }
            assertEquals(OperationCategory.OTHER, expense.category)
            assertEquals(1500L, expense.totalCost)

            val battery =
                database.partDao().getAll().first { it.name.startsWith("Аккумулятор") }
            assertEquals(PartStatus.ACTIVE, battery.status)
            assertEquals(epochDay("2025-05-10"), battery.installedEpochDay)
            assertEquals(30000, battery.installedKm)
            assertEquals(60000, battery.intervalKm)
            assertEquals(36, battery.intervalMonths)
            assertEquals("Запчасть", battery.tag)
            assertEquals("a: AB-60-777; m: ФикцияПартс", battery.notes)

            val pads =
                database.partDao().getAll().first { it.name.startsWith("Колодки") }
            assertEquals(PartStatus.REPLACED, pads.status)
            assertEquals(epochDay("2024-03-01"), pads.installedEpochDay)
            assertEquals(24, pads.intervalMonths)
            assertEquals(epochDay("2025-08-20"), pads.removedEpochDay)
            assertEquals(32400, pads.removedKm)

            val summer =
                database.tireSetDao().getAll().first { it.season == TireSeason.SUMMER }
            assertEquals(TireSetStatus.AWAITING, summer.status)
            assertEquals(epochDay("2025-04-15"), summer.installedEpochDay)
            assertEquals(30500, summer.installedKm)
            assertEquals(epochDay("2025-10-10"), summer.removedEpochDay)
            assertEquals(36200, summer.removedKm)

            val winter =
                database.tireSetDao().getAll().first { it.season == TireSeason.WINTER }
            assertEquals(TireSetStatus.INSTALLED, winter.status)
            assertEquals(epochDay("2025-10-10"), winter.installedEpochDay)
            assertNull(winter.removedEpochDay)

            // Every install/remove point of the source lands in the history.
            val events = database.tireSetEventDao().getAll().sortedBy { it.id }
            assertEquals(listOf(summer.id, summer.id, winter.id), events.map { it.tireSetId })
            assertEquals(listOf(true, false, true), events.map { it.installed })
            assertEquals(
                listOf(epochDay("2025-04-15"), epochDay("2025-10-10"), epochDay("2025-10-10")),
                events.map { it.epochDay },
            )
            assertEquals(listOf(30500, 36200, 36200), events.map { it.km })

            val insurance = database.insuranceDao().getAll().single()
            assertEquals(vehicle.id, insurance.vehicleId)
            assertEquals(InsuranceType.KASKO, insurance.type)
            assertEquals("Финт Страхование", insurance.insurer)
            assertEquals(epochDay("2026-03-15"), insurance.startEpochDay)
            assertEquals(epochDay("2027-03-14"), insurance.endEpochDay)

            val planned = database.plannedMaintenanceDao().getAll().single()
            assertEquals("Замена масла ДВС", planned.title)
            assertEquals(epochDay("2026-12-01"), planned.dueEpochDay)
            assertEquals(45000, planned.dueKm)
            assertEquals("Сервис Фикция, г. Волжск", planned.notes)
        }

    @Test
    fun malformedEvent_reportsError_andStillImportsTheRest() =
        runTest {
            val json =
                """
                {"CarsData":[{"car":{"mark":"Volgoda","model":"Sigma"},
                "events":[
                  {"event":"probeg","date":"не-дата","probeg":"100"},
                  {"event":"probeg","date":"2026-01-02T08:00","probeg":"200"}
                ]}],"Stock":[],"Notes":[]}
                """.trimIndent()
            val summary = importer.import(json.toByteArray(Charsets.UTF_8), createdAtEpochDay = createdAt)

            assertEquals(1, summary.vehicles)
            assertEquals(1, summary.odometerEntries)
            assertEquals(1, summary.errors.size)
            assertEquals(1, database.vehicleDao().getAll().size)
            assertEquals(1, database.odometerDao().getAll().size)
        }

    @Test
    fun multiCarFile_importsEveryVehicle_withOwnChildren() =
        runTest {
            val json =
                """
                {"CarsData":[
                  {"car":{"mark":"Alpha","model":"One"},"events":[
                    {"event":"probeg","date":"2026-01-01T00:00","probeg":"10"}]},
                  {"car":{"mark":"Beta","model":"Two"},"events":[
                    {"event":"service","date":"2026-02-02T00:00","name":"S","type":"ТО"}]}
                ],"Stock":[],"Notes":[]}
                """.trimIndent()
            val summary = importer.import(json.toByteArray(Charsets.UTF_8), createdAtEpochDay = createdAt)

            assertEquals(2, summary.vehicles)
            assertEquals(1, summary.odometerEntries)
            assertEquals(1, summary.operations)

            val vehicles = database.vehicleDao().getAll()
            assertEquals(listOf("Alpha One", "Beta Two"), vehicles.map { it.displayName })
            val alpha = vehicles.first { it.displayName == "Alpha One" }
            val beta = vehicles.first { it.displayName == "Beta Two" }
            assertEquals(listOf(alpha.id), database.odometerDao().getAll().map { it.vehicleId })
            assertEquals(listOf(beta.id), database.operationDao().getAll().map { it.vehicleId })
        }
}
