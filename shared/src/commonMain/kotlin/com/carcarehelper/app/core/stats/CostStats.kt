package com.carcarehelper.app.core.stats

import kotlinx.datetime.LocalDate

/** One expense row from the spend log. */
data class CostEntry(
    val epochDay: Long,
    val category: String,
    val place: String?,
    val totalCost: Long,
)

/**
 * Pure aggregations over the expense log. Maps returned by the grouping
 * functions are ordered by amount descending (ties keep first-appearance
 * order), so callers can render them top-down without re-sorting.
 */
object CostStats {
    /** Sum of all costs. */
    fun total(entries: List<CostEntry>): Long = entries.sumOf { it.totalCost }

    /** Total cost per calendar year, keyed by year. */
    fun byYear(entries: List<CostEntry>): Map<Int, Long> =
        entries
            .groupBy { LocalDate.fromEpochDays(it.epochDay.toInt()).year }
            .mapValues { (_, yearEntries) -> yearEntries.sumOf { it.totalCost } }

    /** Total cost per category, sorted by amount descending. */
    fun byCategory(entries: List<CostEntry>): Map<String, Long> =
        sortedTotals(entries.groupBy { it.category }) { it.totalCost }

    /**
     * Totals of the [topN] most expensive places (default 5). Entries with a
     * null or blank place are excluded — those are not useful for "where do I
     * spend most" lists.
     */
    fun byPlace(
        entries: List<CostEntry>,
        topN: Int = 5,
    ): Map<String, Long> {
        val withPlace =
            entries.mapNotNull { entry ->
                entry.place
                    ?.takeIf { it.isNotBlank() }
                    ?.let { place -> place to entry.totalCost }
            }
        val totals = sortedTotals(withPlace.groupBy({ it.first }, { it.second })) { it }
        return totals.entries.take(topN).associate { it.key to it.value }
    }

    /** Groups → summed, amount-descending map. [value] picks the amount of an entry. */
    private fun <T> sortedTotals(
        grouped: Map<String, List<T>>,
        value: (T) -> Long,
    ): Map<String, Long> =
        grouped
            .map { (key, group) -> key to group.sumOf(value) }
            .sortedByDescending { it.second }
            .toMap()
}
