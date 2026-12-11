package com.carcarehelper.app.ui.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.core.parts.PartTagLocalizer
import com.carcarehelper.app.core.wear.WearThreshold
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.ui.timeline.formatEpochDay
import com.carcarehelper.app.ui.timeline.formatMonths
import com.carcarehelper.app.ui.timeline.formatNumber

/**
 * One consumable at a glance. A part on the car shows its name + tag, wear
 * progress colored by threshold, the remaining km/time text (or an "overdue"
 * marker) and the «Сбросить износ» / «Снять» actions. A part that already came
 * off (the archive) shows the install → removal span it ran instead of wear, and
 * only offers edit and delete — deleting an ACTIVE part would corrupt wear
 * history, so it is never offered there. Tapping the card edits the part.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PartCard(
    part: PartUiModel,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    onResetWear: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    val active = part.entity.status == PartStatus.ACTIVE
    Card(onClick = onEdit, modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = part.entity.name,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                part.entity.tag?.let { TagChip(text = localizedTagText(it)) }
                if (!active) {
                    IconButton(onClick = { onDelete?.invoke() }) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = stringResource(R.string.part_delete_cd),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = stringResource(R.string.part_edit_cd),
                    )
                }
            }
            val wear = part.wear
            if (!active) {
                ArchivedPartContent(part.entity)
            } else if (wear.tracked && wear.fraction != null && wear.threshold != null) {
                LinearProgressIndicator(
                    progress = { wear.fraction },
                    color = wear.threshold.progressColor(),
                    modifier = Modifier.fillMaxWidth(),
                )
                RemainingWearText(wear = wear)
            } else {
                Text(
                    text = stringResource(R.string.parts_untracked),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (onResetWear != null || onRemove != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    onResetWear?.let {
                        TextButton(onClick = it) {
                            Text(stringResource(R.string.parts_action_reset_wear))
                        }
                    }
                    onRemove?.let {
                        TextButton(onClick = it) {
                            Text(stringResource(R.string.action_remove_part))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemainingWearText(
    wear: PartWear,
    modifier: Modifier = Modifier,
) {
    val (text, emphasized) = wear.remainingText()
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color =
                if (emphasized) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
        )
        if (!emphasized && wear.forecastEpochDay != null) {
            Text(
                text = stringResource(R.string.parts_forecast, formatEpochDay(wear.forecastEpochDay)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Remaining summary plus whether it needs the error color (overdue / due now). */
@Composable
private fun PartWear.remainingText(): Pair<String, Boolean> =
    when {
        threshold == WearThreshold.OVERDUE -> stringResource(R.string.parts_overdue) to true
        remainingKm == null && remainingDays == null -> stringResource(R.string.parts_untracked) to false
        else -> {
            val segments =
                buildList {
                    remainingKm?.let { km ->
                        if (km > 0) add(stringResource(R.string.unit_km, formatNumber(km)))
                    }
                    remainingDays?.let { days ->
                        if (days > 0) add(timeSegment(days))
                    }
                }
            if (segments.isEmpty()) {
                stringResource(R.string.parts_due_now) to true
            } else {
                stringResource(R.string.parts_remaining, segments.joinToString(" · ")) to false
            }
        }
    }

@Composable
private fun timeSegment(remainingDays: Long): String =
    if (remainingDays >= MONTHS_THRESHOLD_DAYS) {
        val months = (remainingDays / DAYS_PER_MONTH).coerceAtLeast(1L).toInt()
        val duration = formatMonths(LocalContext.current.resources, months)
        stringResource(R.string.parts_months_approx, duration)
    } else {
        val days = remainingDays.toInt()
        pluralStringResource(R.plurals.parts_days_left, days, days)
    }

@Composable
private fun WearThreshold.progressColor(): Color =
    when (this) {
        WearThreshold.OK -> MaterialTheme.colorScheme.primary
        WearThreshold.APPROACHING -> MaterialTheme.colorScheme.tertiary
        WearThreshold.CRITICAL, WearThreshold.OVERDUE -> MaterialTheme.colorScheme.error
    }

/** Known RU tags render their localized name (see [PartTagLocalizer]); the rest as-is. */
@Composable
private fun localizedTagText(tag: String): String =
    PartTagLocalizer.localizedResId(tag)?.let { stringResource(it) } ?: tag

@Composable
private fun TagChip(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

private const val MONTHS_THRESHOLD_DAYS = 100L

private const val DAYS_PER_MONTH = 30L

private val PREVIEW_OK =
    PartUiModel(
        entity =
            PartEntity(
                id = 1L,
                vehicleId = 1L,
                name = "Engine oil",
                tag = "engine",
                installedEpochDay = 20_600,
                installedKm = 100_000,
                intervalKm = 10_000,
                intervalMonths = 12,
                status = PartStatus.ACTIVE,
            ),
        wear =
            PartWear(
                tracked = true,
                fraction = 0.5f,
                threshold = WearThreshold.OK,
                remainingKm = 5_000,
                remainingDays = 90,
                forecastEpochDay = 20_700,
            ),
    )

private val PREVIEW_OVERDUE =
    PartUiModel(
        entity =
            PartEntity(
                id = 2L,
                vehicleId = 1L,
                name = "Cabin filter",
                installedEpochDay = 19_900,
                installedKm = 95_000,
                intervalMonths = 12,
                status = PartStatus.ACTIVE,
            ),
        wear =
            PartWear(
                tracked = true,
                fraction = 1f,
                threshold = WearThreshold.OVERDUE,
                remainingKm = 0,
                remainingDays = -30,
                forecastEpochDay = null,
            ),
    )

private val PREVIEW_REPLACED =
    PartUiModel(
        entity =
            PartEntity(
                id = 3L,
                vehicleId = 1L,
                name = "Front brake pads",
                tag = "brakes",
                installedEpochDay = 19_400,
                installedKm = 90_000,
                intervalKm = 20_000,
                status = PartStatus.REPLACED,
                removedEpochDay = 20_350,
                removedKm = 106_500,
            ),
        wear =
            PartWear(
                tracked = false,
                fraction = null,
                threshold = null,
                remainingKm = null,
                remainingDays = null,
                forecastEpochDay = null,
            ),
    )

@Preview(showBackground = true)
@Composable
private fun PartCardOkPreview() {
    CarCareHelperTheme {
        PartCard(part = PREVIEW_OK, onEdit = {}, onResetWear = {}, onRemove = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun PartCardOverduePreview() {
    CarCareHelperTheme {
        PartCard(part = PREVIEW_OVERDUE, onEdit = {}, onResetWear = {}, onRemove = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun PartCardReplacedPreview() {
    CarCareHelperTheme {
        PartCard(part = PREVIEW_REPLACED, onEdit = {}, onDelete = {})
    }
}
