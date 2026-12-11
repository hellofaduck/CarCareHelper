package com.carcarehelper.app.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.ui.timeline.formatNumber

/**
 * Statistics card: total spend, spend by year, top categories and top places
 * (from the timeline operations), plus tracked mileage and average km/day
 * (from the odometer log).
 */
@Composable
internal fun VehicleStatsSection(
    stats: VehicleStatsUiState,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!stats.hasExpenses) {
                Text(
                    text = stringResource(R.string.vehicle_stats_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            StatRow(
                label = stringResource(R.string.vehicle_stats_total),
                value = stringResource(R.string.cost_rub, formatNumber(stats.totalCost)),
                isHeadline = true,
            )
            stats.mileageLoggedKm?.let { mileageKm ->
                StatRow(
                    label = stringResource(R.string.vehicle_stats_mileage_logged),
                    value = stringResource(R.string.unit_km, formatNumber(mileageKm)),
                )
            }
            if (stats.byYear.isNotEmpty() || stats.kmByYear.isNotEmpty()) {
                StatsSubHeader(text = stringResource(R.string.vehicle_stats_by_year))
                val costs = stats.byYear.toMap()
                val kilometres = stats.kmByYear.toMap()
                (costs.keys + kilometres.keys).sortedDescending().forEach { year ->
                    val costText = costs[year]?.let { formatCost(it) }
                    val kmText = kilometres[year]?.let { km -> stringResource(R.string.unit_km, formatNumber(km)) }
                    StatRow(label = year.toString(), value = listOfNotNull(costText, kmText).joinToString(" · "))
                }
            }
            if (stats.topCategories.isNotEmpty()) {
                StatsSubHeader(text = stringResource(R.string.vehicle_stats_top_categories))
                stats.topCategories.forEach { (category, total) ->
                    StatRow(label = categoryLabel(category), value = formatCost(total))
                }
            }
            if (stats.topPlaces.isNotEmpty()) {
                StatsSubHeader(text = stringResource(R.string.vehicle_stats_top_places))
                stats.topPlaces.forEach { (place, total) ->
                    StatRow(label = place, value = formatCost(total))
                }
            }
        }
    }
}

@Composable
private fun StatRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    isHeadline: Boolean = false,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style =
                if (isHeadline) {
                    MaterialTheme.typography.titleSmall
                } else {
                    MaterialTheme.typography.bodyMedium
                },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style =
                if (isHeadline) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.bodyMedium
                },
        )
    }
}

@Composable
private fun StatsSubHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun formatCost(total: Long): String = stringResource(R.string.cost_rub, formatNumber(total))

/** Maps a stored operation category name to its localized label. */
@Composable
private fun categoryLabel(category: String): String =
    when (category) {
        "MAINTENANCE" -> stringResource(R.string.category_maintenance)
        "REPAIR" -> stringResource(R.string.category_repair)
        "TUNING" -> stringResource(R.string.category_tuning)
        "TIRE_SERVICE" -> stringResource(R.string.category_tire_service)
        "PART" -> stringResource(R.string.category_part)
        "OTHER" -> stringResource(R.string.category_other)
        else -> category
    }

@Preview(showBackground = true)
@Composable
private fun VehicleStatsSectionPreview() {
    CarCareHelperTheme {
        VehicleStatsSection(
            stats =
                VehicleStatsUiState(
                    hasExpenses = true,
                    totalCost = 186_500,
                    byYear = listOf(2026 to 46_500, 2025 to 140_000),
                    kmByYear = listOf(2026 to 12_300, 2025 to 21_700),
                    topCategories = listOf("MAINTENANCE" to 120_000, "TIRE_SERVICE" to 36_500),
                    topPlaces = listOf("Гараж у Димы" to 120_000),
                    mileageLoggedKm = 20_000,
                ),
        )
    }
}
