package com.carcarehelper.app.ui.services

import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The per-service history filter: operations have no hard link to a preset,
 * so the free-text `place` matches the service name (trimmed, case-folded);
 * works come back newest first as [ServiceWork] rows.
 */
class ServiceWorkHistoryTest {
    @Test
    fun matchesPlaceByName_ignoringCaseAndOuterSpaces() {
        val operations =
            listOf(
                operation(id = 1, place = " Автосервис на Садовой ", epochDay = 20_100),
                operation(id = 2, place = "автосервис на садовой", epochDay = 20_050),
                operation(id = 3, place = "Другой сервис", epochDay = 20_060),
            )

        val works = worksForService(operations, "Автосервис на Садовой")

        // The matching two (ids as titles), the other-place row stays out;
        // newest first.
        assertEquals(listOf("1", "2"), works.map { it.title })
    }

    @Test
    fun returnsWorksNewestFirst_withDateTitleAndKm() {
        val operations =
            listOf(
                operation(id = 1, place = "Сервис", epochDay = 19_900, title = "Замена колодок", km = 118_400),
                operation(id = 2, place = "Сервис", epochDay = 20_150, title = "Замена масла", km = 120_000),
            )

        val works = worksForService(operations, "Сервис")

        assertEquals(
            listOf(
                ServiceWork(epochDay = 20_150, title = "Замена масла", odometerKm = 120_000),
                ServiceWork(epochDay = 19_900, title = "Замена колодок", odometerKm = 118_400),
            ),
            works,
        )
    }

    @Test
    fun operationsWithoutAPlace_areNeverMatches() {
        val works = worksForService(listOf(operation(id = 1, place = null)), "Сервис")

        assertEquals(emptyList<ServiceWork>(), works)
    }

    @Test
    fun blankServiceName_matchesNothing() {
        val works =
            worksForService(
                listOf(operation(id = 1, place = "  ")),
                serviceName = "  ",
            )

        assertEquals(emptyList<ServiceWork>(), works)
    }

    private fun operation(
        id: Long,
        place: String?,
        epochDay: Long = 20_000,
        title: String = id.toString(),
        km: Int? = null,
    ) = OperationEntity(
        id = id,
        vehicleId = 1L,
        epochDay = epochDay,
        odometerKm = km,
        category = OperationCategory.MAINTENANCE,
        title = title,
        place = place,
    )
}
