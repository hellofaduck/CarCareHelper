package com.carcarehelper.app.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.update.ReleaseInfo
import com.carcarehelper.app.update.ReleaseNotes
import com.carcarehelper.app.update.UpdateController
import com.carcarehelper.app.update.UpdateState
import com.carcarehelper.app.update.UpdateUiEvent

/**
 * Self-update card on the Settings tab: ALWAYS rendered. The manual
 * «Проверить обновления» button works regardless of the toggle; the silent
 * once-a-day startup check runs only after the user flips the switch below
 * (and only with a real release slug — see
 * [com.carcarehelper.app.update.UpdateConfig]). Dumb composable — state
 * comes from [UpdateController.state] and the persisted switch from the
 * update settings store; callbacks are wired by the Settings screen. The
 * clipped release notes offer a «Read more» affordance that opens
 * [WhatsNewDialog] locally (UI-only state — see [availableBody]).
 */
@Composable
internal fun UpdateSection(
    card: UpdateCardState,
    onCheck: () -> Unit = {},
    onToggleAutoUpdate: (Boolean) -> Unit = {},
    onDownload: () -> Unit = {},
    onInstall: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // Read-more host: the dialog is a pure rendering of the release the card
    // already holds, so no external state or store access is needed here.
    // Dismissal only closes — the once-per-version marker belongs to the
    // post-update dialog (the AppShell gate), never to the card.
    var showFullNotes by remember { mutableStateOf(false) }
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.update_section_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(R.string.update_current_version, card.currentVersion),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            autoUpdateRow(enabled = card.autoUpdateEnabled, onToggle = onToggleAutoUpdate)
            when (card.state) {
                is UpdateState.Idle ->
                    FilledTonalButton(
                        onClick = onCheck,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.update_action_check))
                    }
                is UpdateState.Checking -> checkingBody()
                is UpdateState.Available ->
                    availableBody(
                        card.state.release,
                        onDownload,
                        onReadFullNotes = { showFullNotes = true },
                    )
                is UpdateState.Downloading -> downloadingBody(card.state.release.versionName, card.state.percent)
                is UpdateState.Ready ->
                    Button(
                        onClick = onInstall,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.update_action_install))
                    }
            }
        }
    }
    // Only while the offer is on screen: any state change (download started,
    // check reset the card) tears the dialog down with the body.
    val available = card.state as? UpdateState.Available
    if (showFullNotes && available != null) {
        WhatsNewDialog(
            versionName = available.release.versionName,
            notes = ReleaseNotes.forDisplay(available.release.notes).orEmpty(),
            onDismiss = { showFullNotes = false },
        )
    }
}

/**
 * The «Автоматическое обновление с GitHub» switch row: OFF by default, and
 * the supporting text states the once-a-day check frequency. The whole row
 * toggles (label and switch are one target); the switch renders state only —
 * same pattern as the Timeline card's switches.
 */
@Composable
private fun autoUpdateRow(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(
                    value = enabled,
                    role = Role.Switch,
                    onValueChange = onToggle,
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.update_auto_title),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(R.string.update_auto_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = null,
        )
    }
}

@Composable
private fun checkingBody() {
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    Text(
        text = stringResource(R.string.update_status_checking),
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun availableBody(
    release: ReleaseInfo,
    onDownload: () -> Unit,
    onReadFullNotes: () -> Unit,
) {
    Text(
        text = stringResource(R.string.update_available, release.versionName),
        style = MaterialTheme.typography.bodyMedium,
    )
    release.notes?.trim()?.takeIf { it.isNotEmpty() }?.let { rawNotes ->
        // User-facing rendering: the machine-readable `sha256:` line never shows.
        ReleaseNotes.forDisplay(rawNotes)?.let { notes ->
            // The 4-line clip stays; the Read-more affordance appears only
            // when the text really overflows (measured, not assumed), so
            // short notes keep the card compact. Tapping opens the same
            // WhatsNewDialog the post-update gate hosts — one shared
            // rendering of the full notes.
            var notesOverflowing by remember(notes) { mutableStateOf(false) }
            Text(
                text = notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = NOTES_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { textLayoutResult -> notesOverflowing = textLayoutResult.hasVisualOverflow },
            )
            if (notesOverflowing) {
                TextButton(onClick = onReadFullNotes) {
                    Text(
                        text = stringResource(R.string.update_notes_read_more),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    Button(
        onClick = onDownload,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.update_action_download))
    }
}

@Composable
private fun downloadingBody(
    versionName: String,
    percent: Int,
) {
    LinearProgressIndicator(
        progress = { percent / PERCENT_FULL.toFloat() },
        modifier = Modifier.fillMaxWidth(),
    )
    Text(
        text = stringResource(R.string.update_status_downloading, percent),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        text = versionName,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Snackbar text for a one-shot update event (mirrors backupEventMessage). */
internal fun updateEventMessage(
    context: Context,
    event: UpdateUiEvent,
): String =
    when (event) {
        UpdateUiEvent.UpToDate -> context.getString(R.string.update_result_uptodate)
        UpdateUiEvent.NotFound -> context.getString(R.string.update_error_not_found)
        UpdateUiEvent.NetworkError -> context.getString(R.string.update_error_network)
        UpdateUiEvent.ChecksumError -> context.getString(R.string.update_error_checksum)
        UpdateUiEvent.GenericError -> context.getString(R.string.update_error_generic)
    }

private const val NOTES_MAX_LINES = 4
private const val PERCENT_FULL = 100

@Preview(showBackground = true)
@Composable
private fun UpdateSectionIdlePreview() {
    CarCareHelperTheme {
        UpdateSection(
            card = UpdateCardState(currentVersion = "0.1.0"),
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun UpdateSectionAvailableRuPreview() {
    CarCareHelperTheme {
        UpdateSection(
            card =
                UpdateCardState(
                    state =
                        UpdateState.Available(
                            release =
                                ReleaseInfo(
                                    tag = "v0.2.0",
                                    versionCode = 2,
                                    versionName = "0.2.0",
                                    apkAssetUrl = "https://example.com/CarCareHelper-0.2.0-2.apk",
                                    apkAssetName = "CarCareHelper-0.2.0-2.apk",
                                    sha256 = null,
                                    notes = "История шин и ускоренный импорт.",
                                ),
                        ),
                    autoUpdateEnabled = true,
                    currentVersion = "0.1.0",
                ),
        )
    }
}
