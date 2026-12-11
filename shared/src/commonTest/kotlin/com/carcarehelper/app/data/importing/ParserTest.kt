package com.carcarehelper.app.data.importing

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParserTest {
    private fun parseFixture(): LegacyParseResult = LegacyCsvParser.parse(LEGACY_ANONYMIZED_CSV.encodeToByteArray())

    @Test
    fun parsesAllSectionsWithExpectedCounts() {
        val result = parseFixture()
        assertEquals(10, result.data.operations.size)
        assertEquals(1, result.data.otherExpenses.size)
        assertEquals(6, result.data.parts.size)
        assertTrue(result.errors.isEmpty(), "expected no errors, got ${result.errors}")
    }

    @Test
    fun escapedQuotesInTitleParseToLiteralQuotes() {
        val result = parseFixture()
        val operation = result.data.operations.first { it.title == "\"Первое\" ТО" }
        assertEquals("ТО", operation.serviceType)
        assertEquals(LocalDateTime(2024, 6, 10, 11, 10), operation.dateTime)
    }

    @Test
    fun multilineDetailsArePreservedWithEmbeddedNewlines() {
        val result = parseFixture()
        val operation = result.data.operations.first { it.title == "ТО и переделка фар" }
        assertEquals(
            "Работы:\nРемонт фар (20000)\n\nДетали:\nФильтр салона (1 шт.)\n" +
                "Масло моторное Синтетик [БрендX, 5w30] (5 л.)",
            operation.details,
        )
        val tuned = result.data.operations.first { it.title == "Детейлинг" }
        assertEquals("Работы:\nХимчистка салона\nПокрытие лаком", tuned.details)
    }

    @Test
    fun batteryRowWithoutOdometerParsesWithNullKm() {
        val result = parseFixture()
        val operation = result.data.operations.first { it.title == "Новый аккумулятор" }
        assertNull(operation.odometerKm)
        assertEquals(LocalDateTime(2024, 5, 17, 19, 54), operation.dateTime)
        assertEquals(12000L, operation.partsCost)
        assertNull(operation.laborCost)
        assertEquals(12000L, operation.totalCost)
        assertNull(operation.place)
    }

    @Test
    fun midnightTimeWithoutLeadingZeroParses() {
        val result = parseFixture()
        val operation = result.data.operations.first { it.title == "Фильтр маслянный" }
        assertEquals(LocalDateTime(2026, 3, 11, 0, 0), operation.dateTime)
        assertEquals(36786, operation.odometerKm)
        assertEquals("Запчасть", operation.serviceType)
        assertEquals(0L, operation.totalCost)
    }

    @Test
    fun insuranceExpenseIsParsed() {
        val result = parseFixture()
        val expense = result.data.otherExpenses.single()
        assertEquals(LocalDateTime(2025, 9, 29, 19, 58), expense.dateTime)
        assertEquals(17980, expense.odometerKm)
        assertEquals("Страховка", expense.title)
        assertEquals(30000L, expense.amount)
        assertNull(expense.place)
    }

    @Test
    fun tireRowsCarryStatusesAndRemovedDate() {
        val result = parseFixture()
        val tires = result.data.parts.filter { it.category == "Шины" }
        assertEquals(2, tires.size)
        val summer = tires.first { it.name == "Летние шины" }
        assertEquals("Снято", summer.status)
        assertEquals(LocalDate(2026, 11, 5), summer.removedDate)
        assertEquals(9000L, summer.price)
        assertEquals(4, summer.quantity)
        assertEquals(36000L, summer.total)
        val winter = tires.first { it.name == "Зимние шины" }
        assertEquals("Установлено", winter.status)
        assertNull(winter.removedDate)
        assertEquals(LocalDate(2024, 11, 19), winter.installedDate)
    }

    @Test
    fun archivedPartHasStatusAndRemovedDate() {
        val result = parseFixture()
        val cabinFilter = result.data.parts.first { it.name == "Фильтр салона" }
        assertEquals("Архив", cabinFilter.status)
        assertEquals(LocalDate(2026, 3, 11), cabinFilter.removedDate)
        assertEquals(LocalDate(2025, 11, 1), cabinFilter.installedDate)
    }

    @Test
    fun wearAndReplaceColumnsStayRawStrings() {
        val result = parseFixture()
        val atFilter = result.data.parts.first { it.name == "Масло АКПП" }
        assertEquals("50.00% по пробегу 20000.00/40000 км. 2 года", atFilter.wear)
        assertEquals("Замена: 20000 км.(на 36400 км.)", atFilter.replaceHint)
        assertNull(atFilter.place)
        val winter = result.data.parts.first { it.name == "Зимние шины" }
        assertEquals("Замена: через 3 года - 19.11.2029", winter.replaceHint)
    }

    @Test
    fun tireServiceOperationParsesQuotedMultilineWork() {
        val result = parseFixture()
        val operation = result.data.operations.first { it.title == "Смена резины на летнюю" }
        assertEquals("Шиномонтаж", operation.serviceType)
        assertEquals("Работы:\nШиномонтаж  (5000)", operation.details)
        assertNull(operation.partsCost)
        assertEquals(5000L, operation.laborCost)
        assertEquals("Сервис А", operation.place)
    }
}
