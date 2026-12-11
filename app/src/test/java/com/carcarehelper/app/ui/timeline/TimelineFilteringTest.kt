package com.carcarehelper.app.ui.timeline

import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/**
 * The PURE timeline filter logic ([filterTimelineRows] and the option-list
 * builders): plain JUnit, no Android — the same rows the feed composable
 * renders go in, the filtered subset comes out with order preserved.
 */
class TimelineFilteringTest {
    // Two distinct years so the year dimension has something to separate.
    private val day2024 = LocalDate.of(2024, 6, 15).toEpochDay()
    private val day2025 = LocalDate.of(2025, 3, 1).toEpochDay()

    private val operation2024 =
        TimelineRow.Operation(
            OperationEntity(
                vehicleId = 1L,
                epochDay = day2024,
                category = OperationCategory.MAINTENANCE,
                title = "Oil change",
            ),
        )
    private val operation2025 =
        TimelineRow.Operation(
            OperationEntity(
                vehicleId = 1L,
                epochDay = day2025,
                category = OperationCategory.REPAIR,
                title = "Alternator swap",
            ),
        )
    private val odometer2025 =
        TimelineRow.OdometerChange(OdometerEntryEntity(vehicleId = 1L, epochDay = day2025, km = 120_000))
    private val oilCheck2024 =
        TimelineRow.OilCheckChange(
            epochDay = day2024,
            km = 118_000,
            levelPercent = 80,
            levelDeltaPercent = null,
        )

    private val rows =
        listOf(operation2024, operation2025, odometer2025, oilCheck2024)

    @Test
    fun allSelection_returnsEveryRow_inOrder() {
        assertEquals(rows, filterTimelineRows(rows, TimelineFilterSelection.ALL))
    }

    @Test
    fun yearFilter_keepsOnlyRowsOfThatYear() {
        val filtered = filterTimelineRows(rows, TimelineFilterSelection(year = 2024))

        assertEquals(listOf(operation2024, oilCheck2024), filtered)
    }

    @Test
    fun typeFilter_keepsOnlyRowsOfThatKind() {
        val filtered =
            filterTimelineRows(rows, TimelineFilterSelection(kind = TimelineRowKind.ODOMETER_CHANGE))

        assertEquals(listOf(odometer2025), filtered)
    }

    @Test
    fun combinedYearAndType_intersectsBothDimensions() {
        val both = filterTimelineRows(rows, TimelineFilterSelection(year = 2025, kind = TimelineRowKind.OPERATION))

        assertEquals(listOf(operation2025), both)

        val otherYearSameType =
            filterTimelineRows(rows, TimelineFilterSelection(year = 2024, kind = TimelineRowKind.OPERATION))
        assertEquals(listOf(operation2024), otherYearSameType)
    }

    @Test
    fun filterMatchingNothing_returnsEmptyResult_andAllRestoresEverything() {
        val filtered =
            filterTimelineRows(rows, TimelineFilterSelection(year = 1999, kind = TimelineRowKind.OIL_CHECK))
        assertEquals(emptyList<TimelineRow>(), filtered)

        // The dropdown's «все» entry maps to nulls — the full list comes back.
        assertEquals(rows, filterTimelineRows(rows, TimelineFilterSelection.ALL))
    }

    @Test
    fun optionLists_derivedDistinctFromRows() {
        // Years: distinct, newest first.
        assertEquals(listOf(2025, 2024), timelineFilterYears(rows))
        // Kinds: only what's present, in stable declaration order.
        assertEquals(
            listOf(TimelineRowKind.OPERATION, TimelineRowKind.ODOMETER_CHANGE, TimelineRowKind.OIL_CHECK),
            timelineFilterKinds(rows),
        )
        assertEquals(
            listOf(TimelineRowKind.OPERATION),
            timelineFilterKinds(listOf(operation2024)),
        )
    }

    @Test
    fun coerce_staleSelectionsFallBackToAll() {
        val coerced =
            coerceTimelineFilter(
                TimelineFilterSelection(year = 1999, kind = TimelineRowKind.OPERATION),
                years = timelineFilterYears(rows),
                kinds = timelineFilterKinds(rows),
            )

        assertEquals(TimelineFilterSelection(kind = TimelineRowKind.OPERATION), coerced)
    }
}
