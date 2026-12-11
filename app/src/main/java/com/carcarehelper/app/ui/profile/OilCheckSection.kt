package com.carcarehelper.app.ui.profile

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import com.carcarehelper.app.data.db.entity.OilCheckEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.ui.parts.DeleteConfirmDialog
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.ui.timeline.formatEpochDay
import com.carcarehelper.app.ui.timeline.formatNumber
import kotlin.math.abs
import kotlin.math.roundToInt

/** The signed change between two consecutive checks (older → newer). */
internal data class OilCheckDelta(
    /** Newer level minus older level, in percent points. */
    val levelPercent: Int,
    /** Newer date minus older date, in days. */
    val days: Long,
    /** Newer odometer minus older odometer; null unless BOTH checks carry one. */
    val km: Int?,
) {
    /**
     * The same change in millilitres: the full 0–100% scale is taken as
     * [OIL_SCALE_MILLILITRES] (a typical crankcase between min and max), so
     * one percent point is 10 ml. Magnitude only — the sign lives in
     * [levelPercent].
     */
    val millilitres: Int get() = abs(levelPercent) * OIL_SCALE_MILLILITRES / 100

    /**
     * Consumption rate of this interval — millilitres burned per 1000 km,
     * computed exactly and rounded for display only. The rate is SHOWN once
     * the interval has accumulated [RATE_MIN_KM] of statistics: a top-up, a
     * garage winter or a 154-km hop carries no rate line, so the parameter
     * never appears from a couple of nearby readings.
     */
    val mlPer1000Km: Int?
        get() {
            val driven = km ?: return null
            if (driven < RATE_MIN_KM || levelPercent >= 0) return null
            return (millilitres * 1000.0 / driven).roundToInt()
        }
}

/** Statistics an interval must cover before its burn rate is shown. */
internal const val RATE_MIN_KM = 1000

/** What the whole 0–100% level scale equals in millilitres. */
internal const val OIL_SCALE_MILLILITRES = 1000

/** Validated input of one recorded oil level check (the record dialog's Save payload). */
data class OilCheckInput(
    val epochDay: Long,
    val odometerKm: Int?,
    val levelPercent: Int,
)

/**
 * One history row: the check itself plus its delta vs the previous (older)
 * check, with that older interval's consumption rate for the dynamics
 * comparison.
 */
internal data class OilCheckRowUi(
    val check: OilCheckEntity,
    val delta: OilCheckDelta?,
    val previousMlPer1000Km: Int? = null,
)

/**
 * Builds the display rows of a car's oil checks, newest first: each check
 * except the oldest carries the simple delta vs the previous check by date
 * (with or without an odometer) — the "−15% in 42 days / 3,100 km" consumption
 * hint. No extrapolation.
 */
internal fun oilCheckRows(checks: List<OilCheckEntity>): List<OilCheckRowUi> {
    val ordered =
        checks.sortedWith(
            compareByDescending<OilCheckEntity> { check -> check.epochDay }
                .thenByDescending { check -> check.id },
        )
    val deltas =
        ordered.mapIndexed { index, check ->
            ordered.getOrNull(index + 1)?.let { older ->
                // Local copies: the entities now live in :shared (another
                // module), so the compiler refuses to smart-cast their
                // public nullable properties in place.
                val newerKm = check.odometerKm
                val olderKm = older.odometerKm
                OilCheckDelta(
                    levelPercent = check.levelPercent - older.levelPercent,
                    days = check.epochDay - older.epochDay,
                    km =
                        if (newerKm != null && olderKm != null) {
                            newerKm - olderKm
                        } else {
                            null
                        },
                )
            }
        }
    return ordered.mapIndexed { index, check ->
        OilCheckRowUi(
            check = check,
            delta = deltas[index],
            previousMlPer1000Km = deltas.getOrNull(index + 1)?.mlPer1000Km,
        )
    }
}

/** The oil section's callbacks, bundled to keep the parameter list within the detekt budget. */
internal data class OilCheckActions(
    val onIntervalChange: (Int?) -> Unit = {},
    val onIntervalKmChange: (Int?) -> Unit = {},
    val onRecordCheck: () -> Unit = {},
    val onDeleteCheck: (id: Long) -> Unit = {},
)

/**
 * «Проверка уровня масла» card of the vehicle profile: the reminder interval
 * (off / 7 / 14 / 30 / 60 days, persisted per car; off until the first check
 * exists anyway), the optional mileage interval next to it (empty = not
 * tracked by km; whole numbers greater than 0 only), the «Записать проверку»
 * action and the history of checks with per-interval consumption hints.
 * Measurement notifications only — the oil-change proposal card lives on
 * the Plan tab now.
 */
@Composable
internal fun OilCheckSection(
    intervalDays: Int?,
    intervalKm: Int?,
    checks: List<OilCheckEntity>,
    actions: OilCheckActions,
    modifier: Modifier = Modifier,
) {
    val onIntervalChange = actions.onIntervalChange
    val onIntervalKmChange = actions.onIntervalKmChange
    val onRecordCheck = actions.onRecordCheck
    val onDeleteCheck = actions.onDeleteCheck

    var pendingDelete by remember { mutableStateOf<OilCheckEntity?>(null) }
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.oil_section_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(R.string.oil_interval_label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                INTERVAL_CHOICES.forEachIndexed { index, choice ->
                    SegmentedButton(
                        selected = choice == intervalDays,
                        onClick = { onIntervalChange(choice) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = INTERVAL_CHOICES.size),
                    ) {
                        Text(intervalChoiceLabel(choice))
                    }
                }
            }
            intervalDays?.let { days ->
                Text(
                    text = stringResource(R.string.oil_interval_caption, days),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (intervalDays != null) {
                OilIntervalKmField(
                    intervalKm = intervalKm,
                    onIntervalKmChange = onIntervalKmChange,
                )
            }
            FilledTonalButton(onClick = onRecordCheck) {
                Text(stringResource(R.string.oil_record_check))
            }
            if (checks.isEmpty()) {
                Text(
                    text = stringResource(R.string.oil_history_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                oilCheckRows(checks).forEach { row ->
                    OilCheckHistoryRow(
                        row = row,
                        onDeleteRequest = { pendingDelete = row.check },
                    )
                }
            }
        }
    }

    pendingDelete?.let { check ->
        // Deleting is the only way to fix a mistyped reading, so the confirm
        // names what goes: the date and the recorded level.
        DeleteConfirmDialog(
            text =
                stringResource(
                    R.string.oil_delete_confirm_text,
                    formatEpochDay(check.epochDay),
                    check.levelPercent,
                ),
            onDismiss = { pendingDelete = null },
            onConfirm = {
                onDeleteCheck(check.id)
                pendingDelete = null
            },
        )
    }
}

@Composable
private fun intervalChoiceLabel(choice: Int?): String =
    if (choice == null) {
        stringResource(R.string.oil_interval_off)
    } else {
        choice.toString()
    }

/** One check line — date, level, odometer when set — plus the consumption hint below. */
@Composable
private fun OilCheckHistoryRow(
    row: OilCheckRowUi,
    onDeleteRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatEpochDay(row.check.epochDay),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(R.string.oil_level_percent, row.check.levelPercent),
                style = MaterialTheme.typography.bodyMedium,
            )
            row.check.odometerKm?.let { km ->
                Text(
                    text = stringResource(R.string.unit_km, formatNumber(km)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.End,
                )
            }
            IconButton(onClick = onDeleteRequest) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.oil_delete_check_cd),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
        row.delta?.let { delta ->
            Text(
                text = oilHintText(delta),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        row.delta?.mlPer1000Km?.let { rate ->
            val rateText = stringResource(R.string.oil_consumption_rate, formatNumber(rate))
            val comparison =
                row.previousMlPer1000Km?.let { previous ->
                    stringResource(R.string.oil_rate_vs_previous, signedRateValue(rate - previous))
                }
            Text(
                text = listOfNotNull(rateText, comparison).joinToString(" "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "+24" / "−13" / "0" for the rate-vs-previous comparison. */
private fun signedRateValue(diff: Int): String =
    when {
        diff > 0 -> "+$diff"
        diff < 0 -> "−${abs(diff)}"
        else -> "0"
    }

/** «−15% (150 ml) in 42 days / 3,100 km»; the km part only when both checks had odometers. */
@Composable
private fun oilHintText(delta: OilCheckDelta): String {
    val signedLevel =
        stringResource(
            if (delta.levelPercent < 0) R.string.oil_delta_down else R.string.oil_delta_up,
            abs(delta.levelPercent),
        ) + stringResource(R.string.oil_delta_ml, formatNumber(delta.millilitres))
    val days = delta.days.toInt()
    var text = LocalContext.current.resources.getQuantityString(R.plurals.oil_hint_days, days, signedLevel, days)
    delta.km?.let { km ->
        text += stringResource(R.string.oil_hint_km, formatNumber(km))
    }
    return text
}

/** Off plus the cadences the section offers; null is "off". */
private val INTERVAL_CHOICES = listOf(null, 7, 14, 30, 60)

/**
 * The profile's lower-half actions — the danger delete plus the oil section's
 * two — bundled so [ProfileContent] stays within detekt's parameter budget.
 * Wired by [ProfileScreen] to the ViewModel.
 */
internal data class ProfileVehicleActions(
    val onCancel: () -> Unit = {},
    val onSaveProfile: (existing: VehicleEntity, input: VehicleFormInput) -> Unit = { _, _ -> },
    val onAttachSts: (AttachmentOwnerType) -> Unit = {},
    val onDeleteVehicle: () -> Unit = {},
    val onOilIntervalChange: (Int?) -> Unit = {},
    val onOilIntervalKmChange: (Int?) -> Unit = {},
    val onOilRecordCheckRequested: () -> Unit = {},
    val onDeleteOilCheck: (id: Long) -> Unit = {},
)

private val PREVIEW_CHECKS =
    listOf(
        OilCheckEntity(id = 2L, vehicleId = 1L, epochDay = 20_142L, odometerKm = 134_100, levelPercent = 80),
        OilCheckEntity(id = 1L, vehicleId = 1L, epochDay = 20_100L, odometerKm = 131_000, levelPercent = 95),
    )

@Preview(showBackground = true)
@Composable
private fun OilCheckSectionPreview() {
    CarCareHelperTheme {
        OilCheckSection(
            intervalDays = 14,
            intervalKm = 10_000,
            checks = PREVIEW_CHECKS,
            actions = OilCheckActions(),
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun OilCheckSectionEmptyPreview() {
    CarCareHelperTheme {
        OilCheckSection(
            intervalDays = null,
            intervalKm = null,
            checks = emptyList(),
            actions = OilCheckActions(),
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun OilCheckSectionRuPreview() {
    CarCareHelperTheme {
        OilCheckSection(
            intervalDays = 30,
            intervalKm = null,
            checks = PREVIEW_CHECKS,
            actions = OilCheckActions(),
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun OilCheckSectionDarkPreview() {
    CarCareHelperTheme {
        OilCheckSection(
            intervalDays = 7,
            intervalKm = null,
            checks = PREVIEW_CHECKS,
            actions = OilCheckActions(),
            modifier = Modifier.padding(16.dp),
        )
    }
}
