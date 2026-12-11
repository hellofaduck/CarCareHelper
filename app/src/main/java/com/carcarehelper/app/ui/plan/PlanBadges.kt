package com.carcarehelper.app.ui.plan

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.core.reminders.ReminderEngine
import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.core.wear.WearThreshold
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.InsuranceType
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.time.LocalDate

/** One chip for every status on the tab — parts, policies and plans share the very same look. */
@Composable
internal fun StatusBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** Wear bucket as a chip: soon → tertiary, critical and overdue → error. */
@Composable
internal fun WearBadge(
    threshold: WearThreshold,
    modifier: Modifier = Modifier,
) {
    val (labelRes, containerColor, contentColor) =
        when (threshold) {
            WearThreshold.APPROACHING, WearThreshold.OK ->
                Triple(
                    R.string.plan_wear_soon,
                    MaterialTheme.colorScheme.tertiaryContainer,
                    MaterialTheme.colorScheme.onTertiaryContainer,
                )
            WearThreshold.CRITICAL, WearThreshold.OVERDUE ->
                Triple(
                    if (threshold ==
                        WearThreshold.CRITICAL
                    ) {
                        R.string.plan_wear_critical
                    } else {
                        R.string.plan_wear_overdue
                    },
                    MaterialTheme.colorScheme.errorContainer,
                    MaterialTheme.colorScheme.onErrorContainer,
                )
        }
    StatusBadge(
        text = stringResource(labelRes),
        containerColor = containerColor,
        contentColor = contentColor,
        modifier = modifier,
    )
}

/**
 * Days-until-expiry badge; the exact number tightens the 30/14/3 buckets from
 * product §6 (expired and ≤3 days → error, ≤14 → tertiary, ≤30 → secondary).
 * An expired policy reads «Просрочено», the same chip a worn-out part carries.
 */
@Composable
internal fun InsuranceDaysBadge(
    endEpochDay: Long,
    modifier: Modifier = Modifier,
) {
    // Read per recomposition: the badge tightens as days pass even while the
    // policy row itself is unchanged.
    val today = LocalDate.now().toEpochDay()
    val daysLeft = endEpochDay - today
    val (contentColor, containerColor) =
        when {
            daysLeft <= 3 -> MaterialTheme.colorScheme.onErrorContainer to MaterialTheme.colorScheme.errorContainer
            daysLeft <= 14 ->
                MaterialTheme.colorScheme.onTertiaryContainer to
                    MaterialTheme.colorScheme.tertiaryContainer
            daysLeft <= 30 ->
                MaterialTheme.colorScheme.onSecondaryContainer to
                    MaterialTheme.colorScheme.secondaryContainer
            else ->
                MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.surfaceVariant
        }
    StatusBadge(
        text =
            if (daysLeft < 0) {
                stringResource(R.string.plan_wear_overdue)
            } else {
                stringResource(R.string.plan_days_left, daysLeft)
            },
        containerColor = containerColor,
        contentColor = contentColor,
        modifier = modifier,
    )
}

/**
 * How a plan stands today, in the badges' terms — the engine's shared plan
 * thresholds (see [ReminderEngine.planDueThreshold]): overdue once its date
 * has passed or its odometer is reached, soon within the same window of the
 * date, null otherwise (also for a plan with no date and no reached odometer).
 */
internal fun planStatus(
    dueEpochDay: Long?,
    dueKm: Int?,
    currentOdometerKm: Int?,
    today: LocalDate,
): WearThreshold? = ReminderEngine.planDueThreshold(dueEpochDay, dueKm, today.toKdx(), currentOdometerKm ?: 0)

/** Localized display name of a policy, used by reminders and the list section. */
@Composable
internal fun insuranceDisplayName(insurance: InsuranceEntity): String =
    insuranceTypeLabel(insurance.type, insurance.customTypeLabel.orEmpty())

@Preview(showBackground = true)
@Composable
private fun WearBadgePreview() {
    CarCareHelperTheme {
        WearBadge(threshold = WearThreshold.APPROACHING)
    }
}

@Preview(showBackground = true)
@Composable
private fun InsuranceDaysBadgePreview() {
    CarCareHelperTheme {
        InsuranceDaysBadge(endEpochDay = LocalDate.now().toEpochDay() + 12)
    }
}

@Preview(showBackground = true)
@Composable
private fun WearBadgeOverduePreview() {
    CarCareHelperTheme {
        WearBadge(threshold = WearThreshold.OVERDUE)
    }
}

@Preview(showBackground = true)
@Composable
private fun InsuranceDaysBadgeExpiredPreview() {
    CarCareHelperTheme {
        InsuranceDaysBadge(endEpochDay = LocalDate.now().toEpochDay() - 2)
    }
}

private val PREVIEW_INSURANCE =
    InsuranceEntity(
        id = 1L,
        vehicleId = 1L,
        type = InsuranceType.KASKO,
        customTypeLabel = null,
        insurer = "Ингосстрах",
        policyNumber = "ХХХ 0123456789",
        endEpochDay = LocalDate.now().toEpochDay() + 12,
    )

@Preview(showBackground = true)
@Composable
private fun InsuranceDisplayNamePreview() {
    CarCareHelperTheme {
        Text(text = insuranceDisplayName(PREVIEW_INSURANCE))
    }
}
