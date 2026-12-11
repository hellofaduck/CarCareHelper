@file:Suppress("InvalidPackageDeclaration")

// `import` is a hard Kotlin keyword, so the package segment is `importing`
// while the directory keeps the mandated `data/import` name; the detekt
// package-to-folder rule is suppressed for that reason only.

package com.carcarehelper.app.data.importing

import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationItemKind
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.repository.OperationItemParams
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.TireSetParams

/** Rows of `Детали` whose Категория marks a tire set rather than a wear part. */
private const val TIRE_CATEGORY = "Шины"

/** Section headers of the legacy `Виды работ и детали` blob, exactly as exported. */
private const val WORKS_SECTION_HEADER = "Работы:"

private const val PARTS_SECTION_HEADER = "Детали:"

/** Sanity guard: a legacy blob must not explode into an unreasonable item table. */
private const val MAX_ITEMS_PER_OPERATION = 50

/** Trailing `(<integer>)` price of a legacy work line, e.g. `Шиномонтаж  (5000)`. */
private val trailingWorkPrice = Regex("""\((\d+)\)$""")

private val serviceTypeToCategory =
    mapOf(
        "ТО" to OperationCategory.MAINTENANCE,
        "Ремонт" to OperationCategory.REPAIR,
        // Legacy `Замена` (part replacement jobs: glass, gearbox, brakes…) is a
        // repair-type operation in this app's category set.
        "Замена" to OperationCategory.REPAIR,
        "Тюнинг" to OperationCategory.TUNING,
        "Шиномонтаж" to OperationCategory.TIRE_SERVICE,
        "Запчасть" to OperationCategory.PART,
        "Другое" to OperationCategory.OTHER,
    )

private val partStatusMapping =
    mapOf(
        "Установлено" to PartStatus.ACTIVE,
        "Архив" to PartStatus.REPLACED,
        "Снято" to PartStatus.REMOVED,
    )

private val tireStatusMapping =
    mapOf(
        "Установлено" to TireSetStatus.INSTALLED,
        "Снято" to TireSetStatus.AWAITING,
        "Архив" to TireSetStatus.RETIRED,
    )

/** Output of [toRepositoryParams]: resolved Params plus rows that could not be mapped. */
data class LegacyMappingResult(
    val operations: List<OperationParams>,
    val parts: List<PartParams>,
    val tireSets: List<TireSetParams>,
    val errors: List<LegacyParseError>,
)

/**
 * Maps parsed legacy rows onto repository Params for [vehicleId]. Service rows
 * with an unmapped `Вид сервиса`, tire rows whose season or status cannot be
 * derived and parts with an unknown status are skipped into
 * [LegacyMappingResult.errors] — no exceptions. `Другие расходы` become
 * [OperationCategory.OTHER] operations (the repository has no expense entity
 * yet); `Износ`/`Замена` raw strings survive as notes until interval
 * extraction lands.
 */
fun LegacyImportData.toRepositoryParams(vehicleId: Long): LegacyMappingResult {
    val errors = mutableListOf<LegacyParseError>()
    val mappedOperations = mutableListOf<OperationParams>()
    for (operation in operations) {
        val category = serviceTypeToCategory[operation.serviceType]
        if (category == null) {
            errors +=
                LegacyParseError(
                    operation.lineNumber,
                    LegacySections.SERVICE,
                    "Unknown service type '${operation.serviceType}'",
                )
        } else {
            mappedOperations +=
                OperationParams(
                    vehicleId = vehicleId,
                    epochDay = operation.dateTime.date.toEpochDays(),
                    odometerKm = operation.odometerKm,
                    category = category,
                    title = operation.title,
                    details = operation.details,
                    partsCost = operation.partsCost,
                    laborCost = operation.laborCost,
                    totalCost = operation.totalCost,
                    place = operation.place,
                    comment = operation.comment,
                    items = parseDetailsItems(operation.details),
                )
        }
    }
    for (expense in otherExpenses) {
        mappedOperations +=
            OperationParams(
                vehicleId = vehicleId,
                epochDay = expense.dateTime.date.toEpochDays(),
                odometerKm = expense.odometerKm,
                category = OperationCategory.OTHER,
                title = expense.title,
                totalCost = expense.amount,
                place = expense.place,
                comment = expense.comment,
            )
    }
    val mappedParts = mutableListOf<PartParams>()
    val tireSets = mutableListOf<TireSetParams>()
    for (part in parts) {
        if (part.category == TIRE_CATEGORY) {
            val tireSet = mapTireSet(part, vehicleId)
            if (tireSet == null) {
                errors +=
                    LegacyParseError(
                        part.lineNumber,
                        LegacySections.PARTS,
                        "Cannot map tire set '${part.name}': unrecognized status '${part.status}' or no season in name",
                    )
            } else {
                tireSets += tireSet
            }
        } else {
            val status = partStatusMapping[part.status]
            if (status == null) {
                errors +=
                    LegacyParseError(
                        part.lineNumber,
                        LegacySections.PARTS,
                        "Unknown part status '${part.status}'",
                    )
            } else {
                mappedParts +=
                    PartParams(
                        vehicleId = vehicleId,
                        name = part.name,
                        tag = part.category,
                        installedEpochDay = part.installedDate.toEpochDays(),
                        installedKm = part.odometerKm,
                        status = status,
                        notes = listOfNotNull(part.wear, part.replaceHint).joinToString("\n").ifBlank { null },
                    )
            }
        }
    }
    return LegacyMappingResult(mappedOperations, mappedParts, tireSets, errors)
}

/**
 * A tire set candidate: brand falls back to the row name when no manufacturer
 * is given; the season is derived from the name (Летние/Зимние шины).
 */
private fun mapTireSet(
    part: LegacyPart,
    vehicleId: Long,
): TireSetParams? {
    val season = deriveTireSeason(part.name)
    val status = tireStatusMapping[part.status]
    if (season == null || status == null) return null
    return TireSetParams(
        vehicleId = vehicleId,
        brand = part.manufacturer ?: part.name,
        model = part.manufacturer?.let { part.name },
        season = season,
        status = status,
        installedEpochDay = part.installedDate.toEpochDays(),
        installedKm = part.odometerKm,
        notes = listOfNotNull(part.number, part.wear).joinToString("\n").ifBlank { null },
    )
}

private fun deriveTireSeason(name: String): TireSeason? =
    when {
        name.contains("летн", ignoreCase = true) -> TireSeason.SUMMER
        name.contains("зим", ignoreCase = true) -> TireSeason.WINTER
        else -> null
    }

/**
 * Structures the legacy `Виды работ и детали` blob into item rows: lines under
 * `Работы:` that end with `(<price>)` become WORK items (name = text before
 * the paren), every line under `Детали:` becomes a PART item with its name
 * verbatim (incl. `(N шт.)`) and no cost — legacy part prices usually live
 * inside the work prices. Unparsable lines and anything outside the two
 * sections stay only in `details` (kept verbatim either way). Blank lines end
 * a section; at most [MAX_ITEMS_PER_OPERATION] items are produced as a sanity
 * guard against a corrupted blob.
 */
private fun parseDetailsItems(details: String?): List<OperationItemParams> {
    if (details == null) return emptyList()
    val items = mutableListOf<OperationItemParams>()
    var section: OperationItemKind? = null
    for (rawLine in details.lines()) {
        val line = rawLine.trim()
        section =
            when {
                line == WORKS_SECTION_HEADER -> OperationItemKind.WORK
                line == PARTS_SECTION_HEADER -> OperationItemKind.PART
                line.isEmpty() -> null
                else -> section?.also { kind -> parseSectionLine(line, kind)?.let(items::add) }
            }
        if (items.size >= MAX_ITEMS_PER_OPERATION) break
    }
    return items.mapIndexed { index, item -> item.copy(sortOrder = index) }
}

/**
 * One non-empty line inside a [kind] section: WORK lines must end with
 * `(<price>)` (otherwise null — the line stays only in details), PART lines
 * always map with a verbatim name and no cost.
 */
private fun parseSectionLine(
    line: String,
    kind: OperationItemKind,
): OperationItemParams? =
    when (kind) {
        OperationItemKind.WORK -> {
            val match = trailingWorkPrice.find(line) ?: return null
            val name = line.substring(0, match.range.first).trim()
            if (name.isEmpty()) return null
            OperationItemParams(
                kind = OperationItemKind.WORK,
                name = name,
                cost = match.groupValues[1].toLong(),
            )
        }
        OperationItemKind.PART ->
            OperationItemParams(
                kind = OperationItemKind.PART,
                name = line,
                cost = null,
            )
    }
