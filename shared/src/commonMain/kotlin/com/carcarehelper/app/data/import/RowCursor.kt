@file:Suppress("InvalidPackageDeclaration")

// `import` is a hard Kotlin keyword, so the package segment is `importing`
// while the directory keeps the mandated `data/import` name; the detekt
// package-to-folder rule is suppressed for that reason only.

package com.carcarehelper.app.data.importing

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.atTime
import kotlinx.datetime.format.Padding

// kotlinx-datetime format builders replace the java.time DateTimeFormatter
// patterns `d.M.yyyy H:mm` / `d.M.yyyy` from the :app days. Padding.NONE
// reproduces the single-`d`/`M`/`H` java pattern semantics (1..2 digits on
// parsing); `year()`/`minute()` keep the 4- and 2-digit java `yyyy`/`mm`.
internal val legacyDateTimeFormat =
    LocalDateTime.Format {
        day(Padding.NONE)
        chars(".")
        monthNumber(Padding.NONE)
        chars(".")
        year()
        chars(" ")
        hour(Padding.NONE)
        chars(":")
        minute()
    }
internal val legacyDateFormat =
    LocalDate.Format {
        day(Padding.NONE)
        chars(".")
        monthNumber(Padding.NONE)
        chars(".")
        year()
    }

/** Signals a malformed data row; converted into a [LegacyParseError] by the parser. */
internal class RowFailure(
    message: String,
) : Exception(message)

/**
 * Trimmed cell access for one data row of the legacy export. Numeric and date
 * cells are tri-state: blank yields null, a value that fails to parse raises
 * [RowFailure] so the whole row lands in the errors list instead of aborting
 * the import.
 */
internal class RowCursor(
    private val fields: List<String>,
    private val byName: Map<String, Int>,
    private val statusIndex: Int?,
) {
    fun cell(name: String): String = byName[name]?.let { fields.getOrNull(it) }?.trim() ?: ""

    /** The unnamed trailing column of the `Детали` section (Установлено/Архив/Снято). */
    fun status(): String = statusIndex?.let { fields.getOrNull(it) }?.trim() ?: ""

    fun text(name: String): String? = cell(name).ifBlank { null }

    fun int(name: String): Int? = parseNumber(name, String::toIntOrNull)

    fun long(name: String): Long? = parseNumber(name, String::toLongOrNull)

    /** Optional `dd.MM.yyyy` cell; blank yields null. */
    fun localDate(name: String): LocalDate? {
        val value = cell(name)
        if (value.isEmpty()) return null
        return try {
            LocalDate.parse(value, legacyDateFormat)
        } catch (expected: IllegalArgumentException) {
            // kotlinx-datetime signals parse failures with IllegalArgumentException
            // (DateTimeFormatException is internal); java.time threw DateTimeParseException.
            // The variable name opts out of detekt's SwallowedException: bad cells
            // are the tolerated outcome this parser exists for.
            throw RowFailure("Column '$name' value '$value' is not a date (${expected.message})")
        }
    }

    /** `dd.MM.yyyy HH:mm` or date-only cell; time defaults to midnight. */
    fun localDateTime(name: String): LocalDateTime {
        val value = cell(name)
        return try {
            if (value.contains(' ')) {
                LocalDateTime.parse(value, legacyDateTimeFormat)
            } else {
                LocalDate.parse(value, legacyDateFormat).atTime(0, 0)
            }
        } catch (expected: IllegalArgumentException) {
            throw RowFailure("Column '$name' value '$value' is not a date/time (${expected.message})")
        }
    }

    private inline fun <T> parseNumber(
        name: String,
        convert: (String) -> T?,
    ): T? {
        val value = cell(name)
        if (value.isEmpty()) return null
        return convert(value) ?: throw RowFailure("Column '$name' value '$value' is not a number")
    }
}
