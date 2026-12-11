package com.carcarehelper.app.ui.settings

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * Timeline card on the Settings tab: the "show odometer changes in the
 * timeline" switch (on by default) and the "show timeline filters" switch
 * (off by default). Dumb composable — the values and the callbacks come from
 * [SettingsViewModel], which delegates to the shared
 * [com.carcarehelper.app.settings.TimelineSettingsStore]; the Timeline
 * collects the same store, so a flip applies live.
 */
@Composable
internal fun TimelineSection(
    showOdometerChanges: Boolean,
    showTimelineFilters: Boolean,
    onToggleOdometerChanges: (Boolean) -> Unit,
    onToggleTimelineFilters: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.timeline_title),
                style = MaterialTheme.typography.titleSmall,
            )
            // The whole row toggles (label and switch are one target); the
            // switch itself renders the state only.
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = showOdometerChanges,
                            role = Role.Switch,
                            onValueChange = onToggleOdometerChanges,
                        ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.settings_show_odometer_changes),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = showOdometerChanges,
                    onCheckedChange = null,
                )
            }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = showTimelineFilters,
                            role = Role.Switch,
                            onValueChange = onToggleTimelineFilters,
                        ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.settings_show_timeline_filters),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = showTimelineFilters,
                    onCheckedChange = null,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TimelineSectionPreview() {
    CarCareHelperTheme {
        TimelineSection(
            showOdometerChanges = true,
            showTimelineFilters = false,
            onToggleOdometerChanges = {},
            onToggleTimelineFilters = {},
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun TimelineSectionRuPreview() {
    CarCareHelperTheme {
        TimelineSection(
            showOdometerChanges = false,
            showTimelineFilters = true,
            onToggleOdometerChanges = {},
            onToggleTimelineFilters = {},
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TimelineSectionDarkPreview() {
    CarCareHelperTheme {
        TimelineSection(
            showOdometerChanges = true,
            showTimelineFilters = true,
            onToggleOdometerChanges = {},
            onToggleTimelineFilters = {},
        )
    }
}
