package com.carcarehelper.app.ui.timeline

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * The scrolling year boundary between day blocks ([timelineFeedEntries]
 * decides where): the year as a bare prominent number, no wording to
 * translate. [stickyHeader] pins it while its year's blocks scroll by — the
 * opaque `surface` background keeps the pinned label readable over the
 * blocks passing underneath.
 */
@Composable
internal fun YearSeparator(
    year: Int,
    modifier: Modifier = Modifier,
) {
    Text(
        text = year.toString(),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier =
            modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(vertical = 8.dp),
    )
}
