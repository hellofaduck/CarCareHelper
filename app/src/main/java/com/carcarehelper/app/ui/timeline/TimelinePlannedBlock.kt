package com.carcarehelper.app.ui.timeline

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.OperationEntity

/**
 * The planned block's LazyColumn items (see [TimelineContent]): a small
 * header, the future-dated day blocks — their rows in italic, the
 * not-yet-happened mark — and a divider BELOW the block, separating it from
 * the history feed. Rendered only when something is planned: an empty block
 * contributes no header and no divider. Item keys are namespaced `planned-`
 * so they cannot collide with the history's `day-` keys. The split itself
 * happens in [TimelineContent]; this only shapes the block.
 */
internal fun LazyListScope.plannedBlockItems(
    plannedGroups: List<Pair<Long, List<TimelineRow>>>,
    onEditOperation: (OperationEntity) -> Unit,
) {
    if (plannedGroups.isEmpty()) return
    item(key = PLANNED_HEADER_KEY) {
        Text(
            text = stringResource(R.string.timeline_planned_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    plannedGroups.forEach { group ->
        item(key = "planned-${group.first}") {
            DayBlock(
                epochDay = group.first,
                rows = group.second,
                onEditOperation = onEditOperation,
                italic = true,
            )
        }
    }
    item(key = PLANNED_DIVIDER_KEY) { HorizontalDivider() }
}

private const val PLANNED_HEADER_KEY = "planned-header"

private const val PLANNED_DIVIDER_KEY = "planned-divider"
