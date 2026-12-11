package com.carcarehelper.app.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.core.wear.WearThreshold
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.ui.timeline.formatEpochDay
import com.carcarehelper.app.ui.timeline.formatNumber
import java.time.LocalDate

/** Section title with an optional trailing text action (e.g. "+ Plan"). */
@Composable
internal fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: () -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        if (actionText != null) {
            TextButton(onClick = onAction) {
                Text(text = actionText, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Friendly "nothing needs attention" card for the reminders section. */
@Composable
internal fun AllUnderControlCard(modifier: Modifier = Modifier) {
    Card(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.plan_reminders_empty_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.plan_reminders_empty_text),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Generic empty-list card: bold line + hint. */
@Composable
internal fun EmptyHintCard(
    title: String,
    hint: String,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** What one reminder card can trigger. */
data class ReminderCardActions(
    val onOpen: () -> Unit,
    val onSnooze: () -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * One reminder: a worn part (threshold + best due estimate) or an expiring
 * insurance policy (days left), with a status chip colored like every other
 * chip on the tab. Tapping the card opens the part or the policy for
 * editing; «Отложить…» silences it until a chosen date and «Убрать» hides it
 * for good — both restorable from the hidden list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderCard(
    reminder: Reminder,
    insuranceDisplayName: String?,
    actions: ReminderCardActions,
    modifier: Modifier = Modifier,
) {
    Card(onClick = actions.onOpen, modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = insuranceDisplayName ?: reminder.name,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = reminderSubtitle(reminder),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Reminder.threshold now lives in :shared; null-check smart
                // casts do not cross module boundaries, so read it locally.
                val threshold = reminder.threshold
                when {
                    threshold != null -> WearBadge(threshold = threshold)
                    else -> InsuranceDaysBadge(endEpochDay = reminder.dueAtEpochDay ?: 0L)
                }
            }
            Row {
                TextButton(onClick = actions.onSnooze) {
                    Text(stringResource(R.string.plan_action_snooze))
                }
                TextButton(onClick = actions.onDismiss) {
                    Text(stringResource(R.string.plan_action_dismiss))
                }
            }
        }
    }
}

/** "due <date> · due at <km>" line built from whatever the engine knows. */
@Composable
private fun reminderSubtitle(reminder: Reminder): String =
    listOfNotNull(
        reminder.dueAtEpochDay
            ?.takeIf { reminder.threshold != null }
            ?.let { epochDay -> stringResource(R.string.plan_due_on_date, formatEpochDay(epochDay)) },
        reminder.dueAtKm
            ?.takeIf { reminder.threshold != null }
            ?.let { km -> stringResource(R.string.plan_due_at_km, formatNumber(km)) },
        reminder.dueAtEpochDay
            ?.takeIf { reminder.threshold == null }
            ?.let { epochDay -> stringResource(R.string.insurance_valid_until, formatEpochDay(epochDay)) },
    ).joinToString(" · ")

/** Actions of [PlannedItemCard] bundled to keep its parameter list small. */
data class PlannedItemActions(
    val onMarkDone: () -> Unit,
    val onCancel: () -> Unit,
    val onToCalendar: () -> Unit,
    val onDelete: () -> Unit = {},
    val onEdit: () -> Unit = {},
)

/**
 * The due line any plan row shows: "due <date> · due at <km>" from whatever
 * due dimensions the row has (both may be present, then both are shown);
 * null when the plan has neither a date nor a due km.
 */
@Composable
internal fun planDueLine(
    dueEpochDay: Long?,
    dueKm: Int?,
): String? =
    listOfNotNull(
        dueEpochDay?.let { epochDay -> stringResource(R.string.plan_due_on_date, formatEpochDay(epochDay)) },
        dueKm?.let { km -> stringResource(R.string.plan_due_at_km, formatNumber(km)) },
    ).joinToString(" · ").ifEmpty { null }

/**
 * One planned maintenance item with mark-done/cancel/calendar status actions,
 * plus edit and delete icons in the header. Delete removes the row outright
 * and lives apart from the status buttons on purpose: "cancel" keeps the item
 * with a CANCELLED status, delete discards it. Tapping the card edits it. A
 * plan whose date has passed (or is close) or whose odometer is reached
 * carries the same status chip the reminders use.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun PlannedItemCard(
    item: PlannedMaintenanceEntity,
    actions: PlannedItemActions,
    modifier: Modifier = Modifier,
    currentOdometerKm: Int? = null,
) {
    // "Today" is read per recomposition, not remembered: the due badge must
    // follow the time axis (a plan passes its term while the card stays on
    // screen) without waiting for the underlying row to change.
    val today = LocalDate.now()
    val status = planStatus(item.dueEpochDay, item.dueKm, currentOdometerKm, today)
    val dueEpochDay = item.dueEpochDay
    Card(onClick = actions.onEdit, modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                if (status != null) {
                    WearBadge(threshold = status)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                IconButton(onClick = actions.onEdit) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = stringResource(R.string.plan_edit_cd),
                    )
                }
                IconButton(onClick = actions.onDelete) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.plan_delete_cd),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
            planDueLine(item.dueEpochDay, item.dueKm)?.let { dueLine ->
                Text(
                    text = dueLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // The countdown shows only while there IS a due date and the chip
            // does not already say «Overdue»: a plan overdue by odometer with
            // its date still ahead must not contradict its chip with a
            // positive count (due today still reads «Days left: 0»).
            if (dueEpochDay != null && status != WearThreshold.OVERDUE) {
                Text(
                    text = stringResource(R.string.plan_days_left, dueEpochDay - today.toEpochDay()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item.notes?.trim()?.takeIf { it.isNotEmpty() }?.let { notes ->
                Text(
                    text = notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                FilledTonalButton(onClick = actions.onMarkDone) {
                    Text(stringResource(R.string.plan_action_done))
                }
                if (item.dueEpochDay != null) {
                    TextButton(onClick = actions.onToCalendar) {
                        Text(stringResource(R.string.plan_action_to_calendar))
                    }
                }
                TextButton(onClick = actions.onCancel) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
    }
}

/** One policy row in the insurance section; tapping opens the editor. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InsuranceListItem(
    insurance: InsuranceEntity,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = insuranceDisplayName(insurance),
                    style = MaterialTheme.typography.titleSmall,
                )
                val details =
                    listOfNotNull(
                        insurance.insurer?.takeIf { it.isNotBlank() },
                        insurance.policyNumber?.takeIf { it.isNotBlank() },
                        stringResource(R.string.insurance_valid_until, formatEpochDay(insurance.endEpochDay)),
                    ).joinToString(" · ")
                Text(
                    text = details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            InsuranceDaysBadge(endEpochDay = insurance.endEpochDay)
        }
    }
}

/**
 * Extracts the policy row id from a reminder key. [Reminder] keys are stable
 * strings of the form "insurance:<id>:<level>" — see
 * [com.carcarehelper.app.core.reminders.Reminder].
 */
internal fun insuranceIdOf(reminder: Reminder): Long? =
    reminder.key
        .takeIf { it.startsWith(INSURANCE_KEY_PREFIX) }
        ?.removePrefix(INSURANCE_KEY_PREFIX)
        ?.substringBefore(':')
        ?.toLongOrNull()

private const val INSURANCE_KEY_PREFIX = "insurance:"
