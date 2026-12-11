package com.carcarehelper.app.ui.timeline

import android.content.res.Resources
import com.carcarehelper.app.R
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Formats an integer with locale grouping separators (120,000 / 120 000). */
internal fun formatNumber(value: Long): String = NumberFormat.getIntegerInstance(Locale.getDefault()).format(value)

/** See [formatNumber]. */
internal fun formatNumber(value: Int): String = formatNumber(value.toLong())

/** Formats an epoch day as a medium localized date (Oct 3, 2024). */
internal fun formatEpochDay(epochDay: Long): String =
    LocalDate
        .ofEpochDay(epochDay)
        .format(
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault()),
        )

/**
 * Renders a month-count duration compactly: below a year as months only, from
 * a year up as years with the month remainder («9 мес.» / "9 mo.",
 * «2 г.» / "2 yr.", «1 г. 3 мес.» / "1 yr 3 mo."). Every month-count shown to
 * the user goes through here so long durations never read as a bare month count.
 */
internal fun formatMonths(
    resources: Resources,
    months: Int,
): String {
    val years = months / MONTHS_PER_YEAR
    val remainderMonths = months % MONTHS_PER_YEAR
    return when {
        years == 0 -> resources.getQuantityString(R.plurals.duration_months_short, months, months)
        remainderMonths == 0 -> resources.getQuantityString(R.plurals.duration_years_short, years, years)
        else ->
            resources.getQuantityString(
                R.plurals.duration_years_months_short,
                years,
                years,
                remainderMonths,
            )
    }
}

private const val MONTHS_PER_YEAR = 12
