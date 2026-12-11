@file:Suppress("InvalidPackageDeclaration")

// `import` is a hard Kotlin keyword, so the package segment is `importing`
// while the directory keeps the mandated `data/import` name; the detekt
// package-to-folder rule is suppressed for that reason only.

package com.carcarehelper.app.data.importing

import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** What the import inserted, plus everything the parser/mapper had to skip. */
data class MyCarImportSummary(
    val vehicles: Int,
    val operations: Int,
    val operationItems: Int,
    val odometerEntries: Int,
    val parts: Int,
    val tireSets: Int,
    val insurances: Int,
    val plannedItems: Int,
    /** Fuel events, dropped on purpose (fuel tracking is out of scope). */
    val skippedFuel: Int,
    /** Undated insurances, unknown event types and Stock/Notes entries. */
    val skippedOther: Int,
    val errors: List<MyCarParseError>,
)

/** Repositories the importer writes to, grouped to keep the constructor small. */
data class MyCarImportRepositories(
    val vehicleRepository: VehicleRepository,
    val odometerRepository: OdometerRepository,
    val operationRepository: OperationRepository,
    val partRepository: PartRepository,
    val tireSetRepository: TireSetRepository,
    val insuranceRepository: InsuranceRepository,
    val plannedMaintenanceRepository: PlannedMaintenanceRepository,
)

/**
 * Runs the MyCar JSON import pipeline end to end:
 * [MyCarJsonParser.parse] → [toVehicleParams]/[toRepositoryParams] →
 * sequential repository inserts, one vehicle per CarsData element (multi-car
 * files import every car).
 *
 * NOT atomic by design — same deliberate trade-off as [LegacyImporter]:
 * there is no cross-repository transaction, so a crash mid-import leaves the
 * earlier rows in place (re-importing duplicates rows, but never silently
 * loses data). [createdAtEpochDay] defaults to import time and is a parameter
 * only so tests stay deterministic. The input bytes are fully read into memory
 * up front (the pre-KMP API took an InputStream); the array is never mutated.
 */
class MyCarImporter(
    private val repositories: MyCarImportRepositories,
    /** Supplies the localized title for tire swaps synthesized from install history. */
    private val tireSwapTitle: () -> String = { DEFAULT_TIRE_SWAP_TITLE },
) {
    suspend fun import(
        input: ByteArray,
        // LocalDate.now().toEpochDay() from the :app days — kotlinx-datetime's
        // common replacement, resolved in the device's default time zone.
        createdAtEpochDay: Long = Clock.System.todayIn(TimeZone.currentSystemDefault()).toEpochDays(),
    ): MyCarImportSummary {
        val parseResult = MyCarJsonParser.parse(input)
        var vehicles = 0
        var operations = 0
        var operationItems = 0
        var odometerEntries = 0
        var parts = 0
        var tireSets = 0
        var insurances = 0
        var plannedItems = 0
        var skippedFuel = 0
        var skippedOther = parseResult.data.stockCount + parseResult.data.notesCount
        for (carData in parseResult.data.cars) {
            val vehicleId = repositories.vehicleRepository.save(carData.toVehicleParams(createdAtEpochDay))
            vehicles++
            val mapping = carData.toRepositoryParams(vehicleId, tireSwapTitle())
            for (entry in mapping.odometerEntries) {
                repositories.odometerRepository.add(entry)
                odometerEntries++
            }
            for (operation in mapping.operations) {
                val operationId = repositories.operationRepository.save(operation)
                if (operation.items.isNotEmpty()) {
                    repositories.operationRepository.saveItems(operationId, operation.items)
                    operationItems += operation.items.size
                }
                operations++
            }
            for (part in mapping.parts) {
                repositories.partRepository.save(part)
                parts++
            }
            for (tireSet in mapping.tireSets) {
                repositories.tireSetRepository.save(tireSet)
                tireSets++
            }
            for (insurance in mapping.insurances) {
                repositories.insuranceRepository.save(insurance)
                insurances++
            }
            for (plannedItem in mapping.plannedItems) {
                repositories.plannedMaintenanceRepository.save(plannedItem)
                plannedItems++
            }
            skippedFuel += mapping.skippedFuel
            skippedOther += mapping.skippedOther
        }
        return MyCarImportSummary(
            vehicles = vehicles,
            operations = operations,
            operationItems = operationItems,
            odometerEntries = odometerEntries,
            parts = parts,
            tireSets = tireSets,
            insurances = insurances,
            plannedItems = plannedItems,
            skippedFuel = skippedFuel,
            skippedOther = skippedOther,
            errors = parseResult.errors,
        )
    }
}
