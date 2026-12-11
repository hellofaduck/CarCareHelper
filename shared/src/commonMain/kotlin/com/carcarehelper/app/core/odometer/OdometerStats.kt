package com.carcarehelper.app.core.odometer

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.math.ceil

/** A single odometer reading captured at a point in time. */
data class OdometerPoint(
    val epochDay: Long,
    val km: Int,
)

/**
 * Pure math over the odometer log: driving pace, target-date projection and
 * entry validation. Points may arrive in any order; functions sort internally.
 */
object OdometerStats {
    /**
     * Average kilometers per day across the log.
     *
     * Span is measured from the earliest to the latest entry; null when there
     * are fewer than two points or all points share the same day (span 0).
     * The result may be negative or zero if the km delta is — the math is
     * reported as-is so callers can detect suspicious data.
     */
    fun averageKmPerDay(points: List<OdometerPoint>): Double? {
        if (points.size < 2) return null
        val first = points.minBy { it.epochDay }
        val last = points.maxBy { it.epochDay }
        val spanDays = last.epochDay - first.epochDay
        return if (spanDays == 0L) null else (last.km - first.km).toDouble() / spanDays
    }

    /**
     * Estimated date of reaching [targetKm] from [currentKm] at the logged pace.
     *
     * Null when the pace is unknown (see [averageKmPerDay]), the pace is not
     * positive (target never reached), or the target is already met
     * (`targetKm <= currentKm`) — callers show "already due" themselves.
     * Rounds up so the projected date never lands before the target is truly
     * reachable.
     */
    fun projectTargetDate(
        points: List<OdometerPoint>,
        currentKm: Int,
        targetKm: Int,
        today: LocalDate,
    ): LocalDate? {
        if (targetKm <= currentKm) return null
        val remainingKm = targetKm - currentKm
        return averageKmPerDay(points)
            ?.takeIf { it > 0.0 }
            ?.let { paceKmPerDay -> today.plus(ceil(remainingKm / paceKmPerDay).toLong(), DateTimeUnit.DAY) }
    }

    /**
     * Typo protection: a new reading must not be lower than the most recent
     * one (equal km is allowed). The most recent point is the one with the
     * highest epochDay; readings on the same day collapse to their maximum km.
     * An empty log accepts anything.
     */
    fun isValidNewEntry(
        points: List<OdometerPoint>,
        newKm: Int,
    ): Boolean {
        if (points.isEmpty()) return true
        val latestDay = points.maxOf { it.epochDay }
        val latestKm = points.asSequence().filter { it.epochDay == latestDay }.maxOf { it.km }
        return newKm >= latestKm
    }

    /**
     * Kilometres driven per calendar year, years ascending.
     *
     * Each consecutive pair of readings (sorted by day) adds
     * `later.km − earlier.km` to the LATER reading's year — a reading closes
     * the interval it ends. The first reading only sets the baseline, and a
     * negative delta (a corrected or wound-back odometer) counts as zero so
     * one bad entry cannot eat a whole year's total.
     */
    fun kmByYear(points: List<OdometerPoint>): List<Pair<Int, Int>> {
        if (points.size < 2) return emptyList()
        val sorted = points.sortedBy { it.epochDay }
        val totals = LinkedHashMap<Int, Int>()
        var previous = sorted.first()
        for (point in sorted.drop(1)) {
            val driven = (point.km - previous.km).coerceAtLeast(0)
            if (driven > 0) {
                val year = LocalDate.fromEpochDays(point.epochDay.toInt()).year
                // MutableMap.merge is JVM-only in the stdlib — accumulate by
                // hand so the same commonMain code compiles for iOS (K/N).
                totals[year] = (totals[year] ?: 0) + driven
            }
            previous = point
        }
        return totals.map { (year, km) -> year to km }
    }
}
