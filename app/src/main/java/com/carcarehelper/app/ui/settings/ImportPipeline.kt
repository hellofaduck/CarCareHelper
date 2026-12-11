package com.carcarehelper.app.ui.settings

import com.carcarehelper.app.core.suspendRunCatching
import com.carcarehelper.app.data.importing.LegacyImportSummary
import com.carcarehelper.app.data.importing.LegacyImporter
import com.carcarehelper.app.data.importing.MyCarImportSummary
import com.carcarehelper.app.data.importing.MyCarImporter
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import java.time.LocalDate

/**
 * Both import pipelines, wired by the screen from the app container.
 * [vehicleRepository] and [importedVehicleName] serve the legacy CSV format,
 * which describes one car without naming it: when the garage is empty the
 * import creates that car instead of refusing to run. [onImported] runs once
 * an import persists at least one row so reminders (e.g. overdue insurances or
 * worn parts) are evaluated immediately instead of waiting for the periodic tick.
 */
class ImportPipeline(
    val legacyImporter: LegacyImporter,
    val myCarImporter: MyCarImporter,
    private val vehicleRepository: VehicleRepository,
    private val importedVehicleName: () -> String,
    private val onImported: () -> Unit = {},
) {
    /**
     * Runs a legacy CSV import into [vehicleId]. A null [vehicleId] means the
     * garage is empty: a car is created for the data, and removed again when
     * the file turns out to contain nothing to import.
     */
    suspend fun importLegacyCsv(
        bytes: ByteArray,
        vehicleId: Long?,
    ): LegacyImportSummary? {
        val targetVehicleId = vehicleId ?: createImportTargetVehicle()
        val summary = suspendRunCatching { legacyImporter.import(bytes, targetVehicleId) }.getOrNull()
        val nothingImported =
            summary?.let { it.operations == 0 && it.parts == 0 && it.tireSets == 0 } ?: true
        if (vehicleId == null && nothingImported) {
            vehicleRepository.deleteById(targetVehicleId)
        }
        if (!nothingImported) {
            onImported()
        }
        return summary
    }

    /**
     * Runs a MyCar JSON import (which creates its own vehicles and child rows)
     * and invokes [onImported] when at least one row was persisted.
     */
    suspend fun importMyCarJson(bytes: ByteArray): MyCarImportSummary? {
        val summary = suspendRunCatching { myCarImporter.import(bytes) }.getOrNull()
        if (summary != null && summary.hasImportedData()) {
            onImported()
        }
        return summary
    }

    private suspend fun createImportTargetVehicle(): Long =
        vehicleRepository.save(
            VehicleParams(
                name = importedVehicleName(),
                make = "",
                model = "",
                createdAtEpochDay = LocalDate.now().toEpochDay(),
            ),
        )
}

private fun MyCarImportSummary.hasImportedData(): Boolean =
    vehicles > 0 ||
        operations > 0 ||
        odometerEntries > 0 ||
        parts > 0 ||
        tireSets > 0 ||
        insurances > 0 ||
        plannedItems > 0
