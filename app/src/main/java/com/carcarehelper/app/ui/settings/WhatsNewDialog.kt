package com.carcarehelper.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * «What's new» dialog of the self-update flow. Hosted in three places, all
 * feeding it OFFLINE content — no network call happens here: by the app shell
 * on the first launch after the APK update installed a new version (that
 * version's notes from the changelog cache), by the Settings screen when a
 * manual check reports up to date and the installed version's cached notes
 * were never shown (sideloaded installs — the shell gate then skips the
 * already-shown version), and by the update card's «Read more» affordance for
 * the full notes of an offered release. The notes render as plain scrollable
 * text (the `sha256:` line is stripped upstream by
 * [com.carcarehelper.app.update.ReleaseNotes]); the dialog is dismissible
 * (backdrop tap or Close) and never blocks anything. Only the shell and
 * Settings hosts write the once-per-version marker on dismissal — the card
 * host does not (that marker belongs to the post-update dialog).
 */
@Composable
internal fun WhatsNewDialog(
    versionName: String,
    notes: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = { Text(stringResource(R.string.whats_new_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.whats_new_version, versionName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Plain scrollable text, no webview: long changelogs scroll
                // while the version line above stays fixed.
                Column(
                    modifier =
                        Modifier
                            .heightIn(max = NOTES_MAX_HEIGHT)
                            .verticalScroll(rememberScrollState()),
                ) {
                    Text(text = notes, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.whats_new_close))
            }
        },
    )
}

private val NOTES_MAX_HEIGHT = 320.dp

@Preview(showBackground = true)
@Composable
private fun WhatsNewDialogPreview() {
    CarCareHelperTheme {
        WhatsNewDialog(
            versionName = "0.2.0",
            notes = "Tire set history.\nFaster CSV import.",
            onDismiss = {},
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun WhatsNewDialogRuPreview() {
    CarCareHelperTheme {
        WhatsNewDialog(
            versionName = "0.2.0",
            notes = "История комплектов шин.\nУскоренный импорт CSV.",
            onDismiss = {},
        )
    }
}
