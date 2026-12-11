package com.carcarehelper.app.ui.settings

import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.importing.LegacyImporter
import com.carcarehelper.app.data.importing.MyCarImportRepositories
import com.carcarehelper.app.data.importing.MyCarImporter
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * A legacy CSV import needs no car to exist: with an empty garage it creates
 * the car the data lands in, and it never creates a second car by accident.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ImportPipelineTest {
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    CarCareDatabase::class.java,
                ).allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun emptyGarage_createsTheCar_andImportsIntoIt() =
        runTest {
            val summary = pipeline().importLegacyCsv(legacyFixture(), vehicleId = null)

            assertNotNull(summary)
            assertEquals(11, summary?.operations)
            val vehicles = vehicleRepository.getAll()
            assertEquals(listOf("Imported car"), vehicles.map { it.name })
            assertEquals(11, operationRepository().observeAllForVehicle(vehicles.single().id).first().size)
        }

    @Test
    fun existingGarage_importsIntoTheGivenCar_andCreatesNoOther() =
        runTest {
            val dailyId =
                vehicleRepository.save(
                    VehicleParams(
                        name = "Daily",
                        make = "Toyota",
                        model = "Corolla",
                        createdAtEpochDay = LocalDate.now().toEpochDay(),
                    ),
                )

            val summary = pipeline().importLegacyCsv(legacyFixture(), vehicleId = dailyId)

            assertEquals(11, summary?.operations)
            assertEquals(listOf("Daily"), vehicleRepository.getAll().map { it.name })
            assertEquals(11, operationRepository().observeAllForVehicle(dailyId).first().size)
        }

    @Test
    fun nothingToImport_leavesNoEmptyCarBehind() =
        runTest {
            val headerOnly = "Сервис\nДата;Пробег\n".toByteArray(Charsets.UTF_8)
            var importedCallbacks = 0

            pipeline(onImported = { importedCallbacks++ }).importLegacyCsv(headerOnly, vehicleId = null)

            assertEquals(emptyList<String>(), vehicleRepository.getAll().map { it.name })
            assertEquals(0, importedCallbacks)
        }

    @Test
    fun legacyCsvImport_withRows_invokesOnImported() =
        runTest {
            var importedCallbacks = 0

            val summary = pipeline(onImported = { importedCallbacks++ }).importLegacyCsv(legacyFixture(), null)

            assertNotNull(summary)
            assertEquals(1, importedCallbacks)
        }

    @Test
    fun myCarJsonImport_withData_invokesOnImported_andEmptyDoesNot() =
        runTest {
            var importedCallbacks = 0
            val emptyJson = """{"CarsData":[],"Stock":[],"Notes":[]}""".toByteArray(Charsets.UTF_8)
            val withInsuranceJson =
                """
                {"CarsData":[{"car":{"mark":"Volgoda","model":"Sigma",
                "osago":"Финт Страхование с 01.01.2024 по 01.01.2025"},
                "events":[]}],"Stock":[],"Notes":[]}
                """.trimIndent().toByteArray(Charsets.UTF_8)

            pipeline(onImported = { importedCallbacks++ }).importMyCarJson(emptyJson)
            assertEquals(0, importedCallbacks)

            val summary = pipeline(onImported = { importedCallbacks++ }).importMyCarJson(withInsuranceJson)
            assertEquals(1, summary?.insurances)
            assertEquals(1, importedCallbacks)
        }

    private fun legacyFixture(): ByteArray {
        val stream =
            javaClass.classLoader.getResourceAsStream("import/legacy-anonymized.csv")
                ?: error("fixture import/legacy-anonymized.csv not on the test classpath")
        return stream.use { it.readBytes() }
    }

    private fun operationRepository() = OperationRepository(database.operationDao())

    private fun pipeline(onImported: () -> Unit = {}): ImportPipeline =
        ImportPipeline(
            legacyImporter =
                LegacyImporter(
                    operationRepository = operationRepository(),
                    partRepository = PartRepository(database.partDao()),
                    tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao()),
                ),
            myCarImporter =
                MyCarImporter(
                    repositories =
                        MyCarImportRepositories(
                            vehicleRepository = vehicleRepository,
                            odometerRepository = OdometerRepository(database.odometerDao()),
                            operationRepository = operationRepository(),
                            partRepository = PartRepository(database.partDao()),
                            tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao()),
                            insuranceRepository = InsuranceRepository(database.insuranceDao()),
                            plannedMaintenanceRepository =
                                PlannedMaintenanceRepository(
                                    database.plannedMaintenanceDao(),
                                ),
                        ),
                ),
            vehicleRepository = vehicleRepository,
            importedVehicleName = { "Imported car" },
            onImported = onImported,
        )
}
