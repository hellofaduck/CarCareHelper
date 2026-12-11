package com.carcarehelper.app.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.carcarehelper.app.R
import com.carcarehelper.app.core.reminders.OilPlanProposal
import com.carcarehelper.app.ui.timeline.formatEpochDay
import com.carcarehelper.app.ui.timeline.formatNumber
import java.time.LocalDate

/**
 * The Plan tab's home of the «Пора менять масло» card (moved here from the
 * profile's oil-check section): creates [OilPlanProposalViewModel], collects
 * the card state and renders the card while its proposal is due and not put
 * off. Renders nothing otherwise.
 */
@Composable
internal fun OilPlanProposalSlot(
    dependencies: OilPlanProposalDependencies,
    modifier: Modifier = Modifier,
) {
    val viewModel: OilPlanProposalViewModel =
        viewModel(
            factory =
                remember(dependencies) {
                    viewModelFactory {
                        initializer { OilPlanProposalViewModel(dependencies) }
                    }
                },
        )
    val card = viewModel.card.collectAsStateWithLifecycle().value ?: return
    OilPlanProposalCard(
        state = card,
        onHide = { viewModel.hideProposal(card.vehicleId, card.proposal) },
        onSnooze = { untilEpochDay -> viewModel.snoozeProposal(card.vehicleId, untilEpochDay) },
        modifier = modifier,
    )
}

/**
 * The proposal card with exactly two actions: «Скрыть» (quiet until the due
 * window changes) and «Отложить до…» (opens the calendar; quiet through the
 * picked day, back the day after).
 */
@Composable
internal fun OilPlanProposalCard(
    state: OilPlanProposalCardState,
    onHide: () -> Unit,
    onSnooze: (untilEpochDay: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var snoozePickerOpen by rememberSaveable { mutableStateOf(false) }
    Card(
        modifier = modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.oil_plan_proposal_title),
                style = MaterialTheme.typography.titleSmall,
            )
            oilProposalDueText(state.proposal)?.let { dueText ->
                Text(
                    text = dueText,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onHide) {
                    Text(stringResource(R.string.oil_plan_proposal_hide))
                }
                FilledTonalButton(onClick = { snoozePickerOpen = true }) {
                    Text(stringResource(R.string.oil_plan_proposal_snooze))
                }
            }
        }
    }

    if (snoozePickerOpen) {
        OilPlanSnoozeDialog(
            onDismiss = { snoozePickerOpen = false },
            onConfirm = { untilEpochDay ->
                snoozePickerOpen = false
                onSnooze(untilEpochDay)
            },
        )
    }
}

/** "Due by Dec 10" / "Due at 130,000 km" / both, whichever dimensions are tracked. */
@Composable
private fun oilProposalDueText(proposal: OilPlanProposal): String? {
    val date = proposal.dueEpochDay?.let { formatEpochDay(it) }
    val km = proposal.dueKm?.let { formatNumber(it) }
    return when {
        date != null && km != null -> stringResource(R.string.oil_plan_proposal_due_both, date, km)
        date != null -> stringResource(R.string.oil_plan_proposal_due_date, date)
        km != null -> stringResource(R.string.oil_plan_proposal_due_km, km)
        else -> null
    }
}

/**
 * «Отложить до…»: a calendar to pick the last quiet day (inclusive). Today
 * counts as a choice too — the card then returns tomorrow. Days before today
 * cannot be chosen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OilPlanSnoozeDialog(
    onDismiss: () -> Unit,
    onConfirm: (untilEpochDay: Long) -> Unit,
) {
    val todayStart = remember { LocalDate.now().toEpochDay() * MILLIS_PER_DAY }
    val pickerState =
        rememberDatePickerState(
            initialSelectedDateMillis = todayStart,
            // Only today and the days ahead can be chosen.
            selectableDates =
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis >= todayStart
                },
        )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    pickerState.selectedDateMillis?.let { millis -> onConfirm(millis / MILLIS_PER_DAY) }
                },
            ) {
                Text(stringResource(R.string.plan_action_snooze_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.oil_plan_snooze_dialog_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(top = 24.dp),
            )
            Text(
                text = stringResource(R.string.oil_plan_snooze_dialog_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            DatePicker(
                state = pickerState,
                title = null,
                headline = null,
            )
        }
    }
}

private const val MILLIS_PER_DAY = 86_400_000L
