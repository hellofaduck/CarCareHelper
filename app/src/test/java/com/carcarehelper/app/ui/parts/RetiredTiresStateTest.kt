package com.carcarehelper.app.ui.parts

import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetEventEntity
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.db.entity.VehicleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * The retired-tires part of [buildPartsUiState]: RETIRED sets leave the active
 * list for [PartsUiState.retiredTires], and their retire date/odometer are the
 * day and km of the set's LAST installed=false history point — derived from the
 * events, never stored twice.
 */
class RetiredTiresStateTest {
    private val vehicle =
        VehicleEntity(
            id = 1L,
            name = "Daily",
            make = "Toyota",
            model = "Corolla",
            createdAtEpochDay = 18_000,
        )

    @Test
    fun retiredSet_movesOutOfTheActiveList_withTheLastRemovalAsItsRetirePoint() {
        val retired = set(id = 3L, status = TireSetStatus.RETIRED)
        val events =
            listOf(
                event(id = 1, tireSetId = 3, epochDay = 19_000, installed = true, km = 50_000),
                event(id = 2, tireSetId = 3, epochDay = 19_200, installed = false, km = 61_000),
                event(id = 3, tireSetId = 3, epochDay = 19_900, installed = true, km = 70_000),
                event(id = 4, tireSetId = 3, epochDay = 20_100, installed = false, km = 91_000),
            )

        val state =
            buildPartsUiState(
                vehicle,
                parts = emptyList(),
                tireSets =
                    listOf(
                        set(id = 1L, status = TireSetStatus.INSTALLED),
                        set(id = 2L, status = TireSetStatus.AWAITING),
                        retired,
                    ),
                tireEvents = events,
                odometerEntries = emptyList(),
                today = LocalDate.now(),
            )

        // Only the installed and awaiting sets stay in the tires section.
        assertEquals(listOf(1L, 2L), state.tireSets.map { it.entity.id })
        val shown = state.retiredTires.single()
        assertEquals(3L, shown.entity.id)
        // The LAST removal of the history wins, not the first.
        assertEquals(20_100L, shown.retireEpochDay)
        assertEquals(91_000, shown.retireKm)
        // The editor must find retired sets too.
        assertEquals(retired, state.tireSet(3L))
    }

    @Test
    fun retiredSets_sortByRetireDateNewestFirst_unknownDateLast() {
        val older = set(id = 2L, status = TireSetStatus.RETIRED, notes = "older")
        val newer = set(id = 3L, status = TireSetStatus.RETIRED)
        val neverMounted = set(id = 4L, status = TireSetStatus.RETIRED)
        val events =
            listOf(
                event(id = 1, tireSetId = 2, epochDay = 19_200, installed = false, km = 61_000),
                event(id = 2, tireSetId = 3, epochDay = 20_100, installed = false, km = 91_000),
            )

        val state =
            buildPartsUiState(
                vehicle,
                parts = emptyList(),
                tireSets = listOf(set(id = 1L, status = TireSetStatus.INSTALLED), older, newer, neverMounted),
                tireEvents = events,
                odometerEntries = emptyList(),
                today = LocalDate.now(),
            )

        assertEquals(listOf(3L, 2L, 4L), state.retiredTires.map { it.entity.id })
        assertNull(state.retiredTires.last().retireEpochDay)
        assertNull(state.retiredTires.last().retireKm)
    }

    @Test
    fun tireSet_lookupIgnoresTheNoTargetId() {
        val state =
            buildPartsUiState(
                vehicle,
                parts = emptyList(),
                tireSets = listOf(set(id = 1L, status = TireSetStatus.AWAITING)),
                tireEvents = emptyList(),
                odometerEntries = emptyList(),
                today = LocalDate.now(),
            )

        assertNull(state.tireSet(0L))
        assertNull(state.tireSet(99L))
        assertEquals(1L, state.tireSet(1L)?.id)
    }

    private fun set(
        id: Long,
        status: TireSetStatus,
        notes: String? = null,
    ): TireSetEntity =
        TireSetEntity(
            id = id,
            vehicleId = 1L,
            brand = "Nokian",
            model = "Hakkapeliitta R3",
            season = TireSeason.WINTER,
            status = status,
            installedEpochDay = 19_900,
            installedKm = 100_000,
            notes = notes,
        )

    private fun event(
        id: Long,
        tireSetId: Long,
        epochDay: Long,
        installed: Boolean,
        km: Int?,
    ): TireSetEventEntity =
        TireSetEventEntity(
            id = id,
            tireSetId = tireSetId,
            epochDay = epochDay,
            installed = installed,
            km = km,
        )
}
