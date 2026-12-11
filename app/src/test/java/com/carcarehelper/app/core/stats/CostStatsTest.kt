package com.carcarehelper.app.core.stats

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class CostStatsTest {
    private fun day(
        year: Int,
        month: Int,
        dayOfMonth: Int,
    ): Long = LocalDate.of(year, month, dayOfMonth).toEpochDay()

    private fun entry(
        year: Int,
        category: String,
        place: String?,
        cost: Long,
    ): CostEntry = CostEntry(epochDay = day(year, 1, 15), category = category, place = place, totalCost = cost)

    @Test
    fun total_emptyList_isZero() {
        assertEquals(0L, CostStats.total(emptyList()))
    }

    @Test
    fun total_sumsAllEntries() {
        val entries =
            listOf(
                entry(2025, "fuel", "Gas station A", 3_000),
                entry(2025, "service", null, 12_000),
                entry(2026, "fuel", "Gas station B", 1_500),
            )
        assertEquals(16_500L, CostStats.total(entries))
    }

    @Test
    fun byYear_emptyList_isEmpty() {
        assertEquals(emptyMap<Int, Long>(), CostStats.byYear(emptyList()))
    }

    @Test
    fun byYear_groupsByCalendarYear() {
        val entries =
            listOf(
                entry(2024, "fuel", null, 1_000),
                entry(2025, "fuel", null, 2_000),
                entry(2025, "service", null, 500),
                entry(2026, "fuel", null, 7_000),
            )
        assertEquals(mapOf(2024 to 1_000L, 2025 to 2_500L, 2026 to 7_000L), CostStats.byYear(entries))
    }

    @Test
    fun byYear_sameYearDifferentMonths_stayGrouped() {
        val entries =
            listOf(
                CostEntry(epochDay = day(2025, 1, 10), category = "fuel", place = null, totalCost = 100),
                CostEntry(epochDay = day(2025, 12, 20), category = "fuel", place = null, totalCost = 200),
            )
        assertEquals(mapOf(2025 to 300L), CostStats.byYear(entries))
    }

    @Test
    fun byCategory_sortedDescendingByAmount() {
        val entries =
            listOf(
                entry(2025, "fuel", null, 1_000),
                entry(2025, "service", null, 5_000),
                entry(2025, "parts", null, 3_000),
            )
        assertEquals(
            listOf("service" to 5_000L, "parts" to 3_000L, "fuel" to 1_000L),
            CostStats.byCategory(entries).entries.map { it.key to it.value },
        )
    }

    @Test
    fun byCategory_sumsSameCategory() {
        val entries =
            listOf(
                entry(2025, "fuel", null, 1_000),
                entry(2025, "fuel", null, 2_000),
                entry(2025, "parts", null, 1_500),
            )
        assertEquals(
            listOf("fuel" to 3_000L, "parts" to 1_500L),
            CostStats.byCategory(entries).entries.map { it.key to it.value },
        )
    }

    @Test
    fun byCategory_tiesKeepFirstAppearanceOrder() {
        val entries =
            listOf(
                entry(2025, "fuel", null, 2_000),
                entry(2025, "parts", null, 2_000),
                entry(2025, "service", null, 2_000),
            )
        assertEquals(
            listOf("fuel", "parts", "service"),
            CostStats.byCategory(entries).keys.toList(),
        )
    }

    @Test
    fun byPlace_excludesNullAndBlank() {
        val entries =
            listOf(
                entry(2025, "fuel", null, 9_000),
                entry(2025, "fuel", "  ", 8_000),
                entry(2025, "fuel", "", 7_000),
                entry(2025, "fuel", "Gas station A", 1_000),
            )
        assertEquals(
            listOf("Gas station A" to 1_000L),
            CostStats.byPlace(entries).entries.map { it.key to it.value },
        )
    }

    @Test
    fun byPlace_topFiveByDefault() {
        val entries =
            listOf(
                entry(2025, "fuel", "P1", 100),
                entry(2025, "fuel", "P2", 300),
                entry(2025, "fuel", "P3", 200),
                entry(2025, "fuel", "P4", 500),
                entry(2025, "fuel", "P5", 400),
                entry(2025, "fuel", "P6", 600),
                entry(2025, "fuel", "P7", 700),
            )
        assertEquals(
            listOf("P7", "P6", "P4", "P5", "P2"),
            CostStats.byPlace(entries).keys.toList(),
        )
    }

    @Test
    fun byPlace_topNParameterLimitsResult() {
        val entries =
            listOf(
                entry(2025, "fuel", "P1", 100),
                entry(2025, "fuel", "P2", 300),
                entry(2025, "fuel", "P3", 200),
            )
        assertEquals(
            listOf("P2" to 300L, "P3" to 200L),
            CostStats.byPlace(entries, topN = 2).entries.map { it.key to it.value },
        )
    }

    @Test
    fun byPlace_sumsSamePlace() {
        val entries =
            listOf(
                entry(2025, "fuel", "Gas station A", 1_000),
                entry(2025, "service", "Gas station A", 2_000),
                entry(2025, "fuel", "Gas station B", 4_000),
            )
        assertEquals(
            listOf("Gas station B" to 4_000L, "Gas station A" to 3_000L),
            CostStats.byPlace(entries).entries.map { it.key to it.value },
        )
    }
}
