@file:Suppress("InvalidPackageDeclaration")

// `import` is a hard Kotlin keyword, so the package segment is `importing`
// while the directory keeps the mandated `data/import` name; the detekt
// package-to-folder rule is suppressed for that reason only.

package com.carcarehelper.app.data.importing

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** Section titles exactly as they appear in the legacy export. */
internal object LegacySections {
    const val SERVICE = "Сервис"
    const val EXPENSES = "Другие расходы"
    const val PARTS = "Детали"
    const val UNKNOWN = "unknown"
}

/** One row of the `Сервис` section, columns mirrored as parsed values. */
data class LegacyOperation(
    val dateTime: LocalDateTime,
    val odometerKm: Int?,
    val serviceType: String,
    val title: String,
    val details: String?,
    val partsCost: Long?,
    val laborCost: Long?,
    val totalCost: Long?,
    val place: String?,
    val comment: String?,
    val lineNumber: Int,
)

/** One row of the `Другие расходы` section. */
data class LegacyExpense(
    val dateTime: LocalDateTime,
    val odometerKm: Int?,
    val title: String,
    val amount: Long?,
    val place: String?,
    val comment: String?,
    val lineNumber: Int,
)

/**
 * One row of the `Детали` section. Wear (`Износ`) and replacement-hint
 * (`Замена`) columns stay raw strings; extracting intervals is a later
 * feature.
 */
data class LegacyPart(
    val installedDate: LocalDate,
    val odometerKm: Int?,
    val category: String,
    val name: String,
    val number: String?,
    val oemNumber: String?,
    val manufacturer: String?,
    val price: Long?,
    val quantity: Int?,
    val total: Long?,
    val description: String?,
    val place: String?,
    val comment: String?,
    val wear: String?,
    val replaceHint: String?,
    val removedDate: LocalDate?,
    val status: String,
    val lineNumber: Int,
)

/** Parsed rows of the whole legacy file, grouped by section. */
data class LegacyImportData(
    val operations: List<LegacyOperation>,
    val otherExpenses: List<LegacyExpense>,
    val parts: List<LegacyPart>,
)

/** A single bad row or structural problem; parsing continues past it. */
data class LegacyParseError(
    val rowLineNumber: Int,
    val section: String,
    val reason: String,
)

/** Tolerant parse outcome: good rows in [data], bad rows in [errors]. */
data class LegacyParseResult(
    val data: LegacyImportData,
    val errors: List<LegacyParseError>,
)
