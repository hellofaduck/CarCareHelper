package com.carcarehelper.app.data.importing

import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationItemKind
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LegacyMapperTest {
    private val vehicleId = 42L

    private fun mapFixture(): LegacyMappingResult =
        LegacyCsvParser.parse(LEGACY_ANONYMIZED_CSV.encodeToByteArray()).data.toRepositoryParams(vehicleId)

    @Test
    fun knownServiceTypesAreMappedAndUnknownOnesGoToErrors() {
        val result = mapFixture()
        // 10 service rows (incl. 2 `Замена` mapped to REPAIR), plus 1 expense = 11 operations.
        assertEquals(11, result.operations.size)
        assertEquals(0, result.errors.size)
        assertEquals(3, result.operations.count { it.category == OperationCategory.MAINTENANCE })
        assertEquals(2, result.operations.count { it.category == OperationCategory.TUNING })
        assertEquals(3, result.operations.count { it.category == OperationCategory.REPAIR })
        assertEquals(1, result.operations.count { it.category == OperationCategory.TIRE_SERVICE })
        assertEquals(1, result.operations.count { it.category == OperationCategory.PART })
        assertEquals(1, result.operations.count { it.category == OperationCategory.OTHER })
    }

    @Test
    fun operationFieldsCarryOverWithEpochDay() {
        val result = mapFixture()
        val tireChange =
            result.operations.first { it.title == "Смена резины на летнюю" }
        assertEquals(vehicleId, tireChange.vehicleId)
        assertEquals(LocalDate(2026, 4, 5).toEpochDays(), tireChange.epochDay)
        assertEquals(36900, tireChange.odometerKm)
        assertEquals("Работы:\nШиномонтаж  (5000)", tireChange.details)
    }

    @Test
    fun detailsSectionsBecomeOperationItems() {
        val result = mapFixture()
        val items = result.operations.flatMap { operation -> operation.items }
        // 4 priced `Работы:` lines + 6 `Детали:` lines across the fixture.
        assertEquals(4, items.count { it.kind == OperationItemKind.WORK })
        assertEquals(6, items.count { it.kind == OperationItemKind.PART })

        // The fixture's `Шиномонтаж  (5000)` line: name before the paren, price parsed.
        val tireChange = result.operations.first { it.title == "Смена резины на летнюю" }
        val work = tireChange.items.single()
        assertEquals(OperationItemKind.WORK, work.kind)
        assertEquals("Шиномонтаж", work.name)
        assertEquals(5000L, work.cost)
        assertEquals(0, work.sortOrder)

        // A mixed record: priced work first, then part lines verbatim, no cost.
        val service = result.operations.first { it.title == "ТО и переделка фар" }
        assertEquals("Ремонт фар", service.items[0].name)
        assertEquals(20000L, service.items[0].cost)
        assertEquals(
            listOf("Фильтр салона (1 шт.)", "Масло моторное Синтетик [БрендX, 5w30] (5 л.)"),
            service.items.drop(1).map { item -> item.name },
        )
        assertTrue(service.items.drop(1).all { item -> item.kind == OperationItemKind.PART && item.cost == null })
        assertEquals(listOf(0, 1, 2), service.items.map { item -> item.sortOrder })

        // Work lines without a `(<price>)` suffix and blobs without section
        // headers stay only in details — no junk items.
        assertTrue(
            result.operations
                .first { it.title == "Детейлинг" }
                .items
                .isEmpty(),
        )
        assertTrue(
            result.operations
                .first { it.title == "Фильтр маслянный" }
                .items
                .isEmpty(),
        )
    }

    @Test
    fun otherExpenseBecomesOtherOperation() {
        val result = mapFixture()
        val insurance = result.operations.first { it.title == "Страховка" }
        assertEquals(OperationCategory.OTHER, insurance.category)
        assertEquals(LocalDate(2025, 9, 29).toEpochDays(), insurance.epochDay)
        assertEquals(30000L, insurance.totalCost)
        assertEquals(17980, insurance.odometerKm)
    }

    @Test
    fun partsAreMappedWithStatusesAndRawNotes() {
        val result = mapFixture()
        assertEquals(4, result.parts.size)
        assertEquals(3, result.parts.count { it.status == PartStatus.ACTIVE })
        assertEquals(1, result.parts.count { it.status == PartStatus.REPLACED })
        val cabinFilter = result.parts.first { it.name == "Фильтр салона" }
        assertEquals(PartStatus.REPLACED, cabinFilter.status)
        assertEquals("Фильтр", cabinFilter.tag)
        assertEquals(LocalDate(2025, 11, 1).toEpochDays(), cabinFilter.installedEpochDay)
        assertEquals(31367, cabinFilter.installedKm)
        assertTrue(cabinFilter.notes!!.startsWith("70.00% по пробегу 4900.00/7000 км. 4 месяца"))
    }

    @Test
    fun tireRowsBecomeTireSetCandidates() {
        val result = mapFixture()
        assertEquals(2, result.tireSets.size)
        val summer = result.tireSets.first { it.model == "Летние шины" }
        assertEquals("БрендT", summer.brand)
        assertEquals(TireSeason.SUMMER, summer.season)
        assertEquals(TireSetStatus.AWAITING, summer.status) // legacy `Снято`: off the car, stored
        assertEquals(LocalDate(2025, 4, 9).toEpochDays(), summer.installedEpochDay)
        assertEquals(20000, summer.installedKm)
        assertTrue(summer.notes!!.contains("G123"))
        val winter = result.tireSets.first { it.model == "Зимние шины" }
        assertEquals("БрендN", winter.brand)
        assertEquals(TireSeason.WINTER, winter.season)
        assertEquals(TireSetStatus.INSTALLED, winter.status)
    }

    @Test
    fun unknownPartStatusGoesToErrors() {
        val data =
            LegacyImportData(
                operations = emptyList(),
                otherExpenses = emptyList(),
                parts =
                    listOf(
                        LegacyPart(
                            installedDate = LocalDate(2024, 1, 1),
                            odometerKm = 1000,
                            category = "Фильтр",
                            name = "Тест",
                            number = null,
                            oemNumber = null,
                            manufacturer = null,
                            price = null,
                            quantity = 1,
                            total = null,
                            description = null,
                            place = null,
                            comment = null,
                            wear = null,
                            replaceHint = null,
                            removedDate = null,
                            status = "НЛО",
                            lineNumber = 9,
                        ),
                    ),
            )
        val result = data.toRepositoryParams(vehicleId)
        assertTrue(result.parts.isEmpty())
        assertEquals(1, result.errors.size)
        assertTrue(result.errors[0].reason.contains("НЛО"))
    }

    @Test
    fun tireSeasonNotDerivableGoesToErrors() {
        val data =
            LegacyImportData(
                operations = emptyList(),
                otherExpenses = emptyList(),
                parts =
                    listOf(
                        LegacyPart(
                            installedDate = LocalDate(2024, 1, 1),
                            odometerKm = null,
                            category = "Шины",
                            name = "Непонятные шины",
                            number = null,
                            oemNumber = null,
                            manufacturer = null,
                            price = null,
                            quantity = 4,
                            total = null,
                            description = null,
                            place = null,
                            comment = null,
                            wear = null,
                            replaceHint = null,
                            removedDate = null,
                            status = "Установлено",
                            lineNumber = 3,
                        ),
                    ),
            )
        val result = data.toRepositoryParams(vehicleId)
        assertTrue(result.tireSets.isEmpty())
        assertEquals(1, result.errors.size)
        assertEquals("Детали", result.errors[0].section)
    }

    @Test
    fun emptyExpenseAmountMapsToNullTotal() {
        val data =
            LegacyImportData(
                operations = emptyList(),
                otherExpenses =
                    listOf(
                        LegacyExpense(
                            dateTime = LocalDateTime(2024, 2, 2, 8, 0),
                            odometerKm = null,
                            title = "Мойка",
                            amount = null,
                            place = null,
                            comment = null,
                            lineNumber = 2,
                        ),
                    ),
                parts = emptyList(),
            )
        val result = data.toRepositoryParams(vehicleId)
        assertEquals(null, result.operations.single().totalCost)
        assertEquals("Мойка", result.operations.single().title)
    }
}
