package com.carcarehelper.app.ui.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.ui.timeline.formatEpochDay
import com.carcarehelper.app.ui.timeline.formatNumber

/** "Nokian Hakkapeliitta" — brand plus model (or size when the model is blank). */
internal fun TireSetEntity.displayName(): String = listOfNotNull(brand, model ?: size).joinToString(" ")

/**
 * One tire set at a glance: brand/model, size + season, mileage and status chip;
 * install/retire actions follow the lifecycle state machine. Every status offers
 * the edit action; a retired set also shows when and at what odometer it was
 * written off, plus its notes.
 */
@Composable
internal fun TireSetCard(
    set: TireSetUiModel,
    onInstall: () -> Unit,
    onRetire: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: () -> Unit = {},
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(text = set.entity.displayName(), style = MaterialTheme.typography.titleMedium)
                    val subtitle =
                        listOfNotNull(set.entity.size, seasonLabel(set.entity.season)).joinToString(" · ")
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusChip(status = set.entity.status)
                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = stringResource(R.string.tire_edit_cd),
                    )
                }
            }
            Text(
                text = mileageText(set.mileageKm),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (set.entity.status == TireSetStatus.RETIRED) {
                RetiredTireContent(set)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (set.entity.status == TireSetStatus.AWAITING) {
                        FilledTonalButton(onClick = onInstall) {
                            Text(stringResource(R.string.action_install))
                        }
                    }
                    TextButton(onClick = onRetire) {
                        Text(stringResource(R.string.action_retire))
                    }
                }
            }
        }
    }
}

/**
 * The retire point of a written-off set — the day and odometer of its last
 * recorded removal (the history's «came off» entry), then its notes. Both are
 * optional: a set retired without a recorded removal shows a dash.
 */
@Composable
internal fun RetiredTireContent(set: TireSetUiModel) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = stringResource(R.string.tire_retired_at, retiredPointText(set)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        set.entity.notes?.let { notes ->
            Text(
                text = notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun retiredPointText(set: TireSetUiModel): String {
    val unknown = stringResource(R.string.part_history_unknown)
    val date = set.retireEpochDay?.takeIf { it > 0 }?.let(::formatEpochDay) ?: unknown
    val distance = set.retireKm?.let { stringResource(R.string.unit_km, formatNumber(it)) } ?: unknown
    return "$date · $distance"
}

@Composable
private fun mileageText(mileageKm: Int?): String =
    if (mileageKm == null) {
        stringResource(R.string.tire_never_installed)
    } else {
        stringResource(
            R.string.tire_mileage,
            stringResource(R.string.unit_km, formatNumber(mileageKm)),
        )
    }

@Composable
internal fun seasonLabel(season: TireSeason): String =
    when (season) {
        TireSeason.SUMMER -> stringResource(R.string.tire_season_summer)
        TireSeason.WINTER -> stringResource(R.string.tire_season_winter)
        TireSeason.ALL_SEASON -> stringResource(R.string.tire_season_all_season)
    }

@Composable
private fun StatusChip(
    status: TireSetStatus,
    modifier: Modifier = Modifier,
) {
    val (label, container, content) =
        when (status) {
            TireSetStatus.INSTALLED ->
                Triple(
                    stringResource(R.string.tire_status_installed),
                    MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.colorScheme.onPrimaryContainer,
                )
            TireSetStatus.AWAITING ->
                Triple(
                    stringResource(R.string.tire_status_awaiting),
                    MaterialTheme.colorScheme.secondaryContainer,
                    MaterialTheme.colorScheme.onSecondaryContainer,
                )
            TireSetStatus.RETIRED ->
                Triple(
                    stringResource(R.string.tire_status_retired),
                    MaterialTheme.colorScheme.surfaceVariant,
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
        }
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.small, modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

private val PREVIEW_INSTALLED =
    TireSetUiModel(
        entity =
            TireSetEntity(
                id = 1L,
                vehicleId = 1L,
                brand = "Nokian",
                model = "Hakkapeliitta R3",
                size = "205/55 R16",
                season = TireSeason.WINTER,
                status = TireSetStatus.INSTALLED,
                installedEpochDay = 20_000,
                installedKm = 100_000,
            ),
        mileageKm = 35_000,
    )

private val PREVIEW_AWAITING =
    TireSetUiModel(
        entity =
            TireSetEntity(
                id = 2L,
                vehicleId = 1L,
                brand = "Michelin",
                model = "Primacy 4",
                size = "205/55 R16",
                season = TireSeason.SUMMER,
                status = TireSetStatus.AWAITING,
            ),
        mileageKm = 80_000,
    )

private val PREVIEW_RETIRED =
    TireSetUiModel(
        entity =
            TireSetEntity(
                id = 3L,
                vehicleId = 1L,
                brand = "Kama",
                model = "Euro 236",
                size = "185/65 R15",
                season = TireSeason.SUMMER,
                status = TireSetStatus.RETIRED,
                installedEpochDay = 18_000,
                installedKm = 40_000,
                removedEpochDay = 19_200,
                removedKm = 61_000,
                notes = "Shoulder worn past the marker",
            ),
        mileageKm = 21_000,
        retireEpochDay = 19_200,
        retireKm = 61_000,
    )

@Preview(showBackground = true)
@Composable
private fun TireSetCardInstalledPreview() {
    CarCareHelperTheme {
        TireSetCard(set = PREVIEW_INSTALLED, onInstall = {}, onRetire = {}, onEdit = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun TireSetCardAwaitingPreview() {
    CarCareHelperTheme {
        TireSetCard(set = PREVIEW_AWAITING, onInstall = {}, onRetire = {}, onEdit = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun TireSetCardRetiredPreview() {
    CarCareHelperTheme {
        TireSetCard(set = PREVIEW_RETIRED, onInstall = {}, onRetire = {}, onEdit = {})
    }
}
