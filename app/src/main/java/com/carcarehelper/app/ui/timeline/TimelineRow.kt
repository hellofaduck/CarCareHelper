package com.carcarehelper.app.ui.timeline

import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.OilCheckEntity
import com.carcarehelper.app.data.db.entity.OperationEntity

/**
 * One row of the merged day-grouped feed: a service record, or a standalone
 * odometer reading (what [timelineRows] builds from the two lists).
 */
internal sealed interface TimelineRow {
    val epochDay: Long

    /** A service record; tapping it opens the edit form. */
    data class Operation(
        val operation: OperationEntity,
    ) : TimelineRow {
        override val epochDay: Long get() = operation.epochDay
    }

    /** An odometer reading with no operation of its day carrying it. */
    data class OdometerChange(
        val entry: OdometerEntryEntity,
    ) : TimelineRow {
        override val epochDay: Long get() = entry.epochDay
    }

    /**
     * An oil check that also moved the odometer: one combined row carrying
     * the new reading, the level and the level's delta vs the check before.
     */
    data class OilCheckChange(
        override val epochDay: Long,
        val km: Int,
        val levelPercent: Int,
        val levelDeltaPercent: Int?,
    ) : TimelineRow
}

/**
 * Merges the feed sources into one row list: operations first (repository
 * order), then the standalone odometer readings of the day. The caller groups
 * the result by [TimelineRow.epochDay], newest day first.
 */
internal fun timelineRows(
    operations: List<OperationEntity>,
    odometerChanges: List<OdometerEntryEntity>,
    oilChecks: List<OilCheckEntity> = emptyList(),
): List<TimelineRow> {
    // Newest first (matching repository order), so each check's predecessor for
    // the delta sits one index later across ALL checks — with or without an
    // odometer reading.
    val orderedChecks =
        oilChecks.sortedWith(
            compareByDescending<OilCheckEntity> { check -> check.epochDay }
                .thenByDescending { check -> check.id },
        )
    val byDayAndKm =
        orderedChecks
            .withIndex()
            .filter { indexed -> indexed.value.odometerKm != null }
            .associateBy { indexed -> indexed.value.epochDay to indexed.value.odometerKm }
    return operations.map { operation -> TimelineRow.Operation(operation) } +
        odometerChanges.map { entry ->
            val match = byDayAndKm[entry.epochDay to entry.km]
            if (match == null) {
                TimelineRow.OdometerChange(entry)
            } else {
                val check = match.value
                val predecessor = orderedChecks.getOrNull(match.index + 1)
                TimelineRow.OilCheckChange(
                    epochDay = entry.epochDay,
                    km = entry.km,
                    levelPercent = check.levelPercent,
                    levelDeltaPercent =
                        predecessor?.let { older -> check.levelPercent - older.levelPercent },
                )
            }
        }
}

/** The operation an [TimelineRow.Operation] row wraps, or null for odometer rows. */
internal fun TimelineRow.operationOrNull(): OperationEntity? = (this as? TimelineRow.Operation)?.operation
