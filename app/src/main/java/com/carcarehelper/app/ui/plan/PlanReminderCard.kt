package com.carcarehelper.app.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.core.reminders.PlanReminder
import com.carcarehelper.app.core.wear.WearThreshold
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.ui.timeline.formatEpochDay
import com.carcarehelper.app.ui.timeline.formatNumber
import java.time.LocalDate

/**
 * One plan reminder in the «Напоминания» block: the plan's title, its due
 * point (date and/or odometer) and the same status chip the engine's
 * thresholds produce — «Скоро» while the deadline is close, «Просрочено» past
 * it. Tapping the card opens the plan for editing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanReminderCard(
    card: PlanReminder,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(onClick = onOpen, modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = card.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = dueLine(card),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            WearBadge(threshold = card.threshold)
        }
    }
}

/**
 * "due <date> · due at <km>" from whatever due dimensions the plan has; the
 * selection guarantees at least one (the threshold needs a due point).
 */
@Composable
private fun dueLine(card: PlanReminder): String =
    listOfNotNull(
        card.dueEpochDay?.let { epochDay -> stringResource(R.string.plan_due_on_date, formatEpochDay(epochDay)) },
        card.dueKm?.let { km -> stringResource(R.string.plan_due_at_km, formatNumber(km)) },
    ).joinToString(" · ")

@Preview(showBackground = true)
@Composable
private fun PlanReminderCardOverduePreview() {
    CarCareHelperTheme {
        PlanReminderCard(
            card =
                PlanReminder(
                    planId = 1L,
                    title = "ТО-5",
                    dueEpochDay = LocalDate.now().toEpochDay() - 2,
                    dueKm = null,
                    threshold = WearThreshold.OVERDUE,
                ),
            onOpen = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PlanReminderCardSoonPreview() {
    CarCareHelperTheme {
        PlanReminderCard(
            card =
                PlanReminder(
                    planId = 2L,
                    title = "Замена салонного фильтра",
                    dueEpochDay = LocalDate.now().toEpochDay() + 10,
                    dueKm = 150_000,
                    threshold = WearThreshold.APPROACHING,
                ),
            onOpen = {},
        )
    }
}
