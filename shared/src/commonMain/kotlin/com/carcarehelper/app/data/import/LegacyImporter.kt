@file:Suppress("InvalidPackageDeclaration")

// `import` is a hard Kotlin keyword, so the package segment is `importing`
// while the directory keeps the mandated `data/import` name; the detekt
// package-to-folder rule is suppressed for that reason only.

package com.carcarehelper.app.data.importing

import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.TireSetRepository

/** What the import inserted, plus everything the parser/mapper had to skip. */
data class LegacyImportSummary(
    val operations: Int,
    val parts: Int,
    val tireSets: Int,
    val errors: List<LegacyParseError>,
)

/**
 * Runs the legacy CSV import pipeline end to end for one vehicle:
 * [LegacyCsvParser.parse] → [toRepositoryParams] → sequential repository
 * inserts of operations (with their parsed works/parts item rows), parts and
 * tire sets.
 *
 * NOT atomic by design: there is no cross-repository transaction, so a crash
 * mid-import leaves the earlier rows in place (acceptable for a single-user
 * local app — re-importing duplicates rows, but never silently loses data).
 * The input bytes are fully read into memory up front (the pre-KMP API took
 * an InputStream); the array is never mutated.
 */
class LegacyImporter(
    private val operationRepository: OperationRepository,
    private val partRepository: PartRepository,
    private val tireSetRepository: TireSetRepository,
) {
    suspend fun import(
        input: ByteArray,
        vehicleId: Long,
    ): LegacyImportSummary {
        val parseResult = LegacyCsvParser.parse(input)
        val mapping = parseResult.data.toRepositoryParams(vehicleId)
        var operations = 0
        for (params in mapping.operations) {
            val operationId = operationRepository.save(params)
            if (params.items.isNotEmpty()) {
                operationRepository.saveItems(operationId, params.items)
            }
            operations++
        }
        var parts = 0
        for (params in mapping.parts) {
            partRepository.save(params)
            parts++
        }
        var tireSets = 0
        for (params in mapping.tireSets) {
            tireSetRepository.save(params)
            tireSets++
        }
        return LegacyImportSummary(
            operations = operations,
            parts = parts,
            tireSets = tireSets,
            errors = parseResult.errors + mapping.errors,
        )
    }
}
