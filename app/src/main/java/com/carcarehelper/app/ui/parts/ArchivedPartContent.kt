package com.carcarehelper.app.ui.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.ui.timeline.formatEpochDay
import com.carcarehelper.app.ui.timeline.formatNumber

/** How a part that came off is listed: its fate, then the span it ran through. */
@Composable
internal fun ArchivedPartContent(part: PartEntity) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text =
                when (part.status) {
                    PartStatus.REPLACED -> stringResource(R.string.part_status_replaced)
                    else -> stringResource(R.string.part_status_removed)
                },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HistoryLine(R.string.part_history_installed, pointText(part.installedEpochDay, part.installedKm))
        HistoryLine(R.string.part_history_removed, pointText(part.removedEpochDay, part.removedKm))
        val ranKm = part.ranKm()
        if (ranKm != null) {
            HistoryLine(R.string.part_history_ran, stringResource(R.string.unit_km, formatNumber(ranKm)))
        }
    }
}

/** Kilometers the part ran while it was on the car, when both readings are known. */
private fun PartEntity.ranKm(): Int? {
    val from = installedKm
    val to = removedKm
    if (from == null || to == null) return null
    return (to - from).coerceAtLeast(0)
}

/** "05.04.2026 · 36,900 km" — an em dash stands in for a date or odometer the source never had. */
@Composable
private fun pointText(
    epochDay: Long?,
    km: Int?,
): String {
    val unknown = stringResource(R.string.part_history_unknown)
    val date = epochDay?.takeIf { it > 0 }?.let(::formatEpochDay) ?: unknown
    val distance = km?.let { stringResource(R.string.unit_km, formatNumber(it)) } ?: unknown
    return "$date · $distance"
}

@Composable
private fun HistoryLine(
    labelRes: Int,
    value: String,
) {
    Text(
        text = stringResource(labelRes, value),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
