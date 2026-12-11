package com.carcarehelper.app.data.importing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ParserEdgeTest {
    private val serviceHeader =
        "Дата;Пробег;Вид сервиса;Название;Виды работ и детали;Стоимость деталей;Стоимость работ;Сумма;Место;Комментарий"

    private fun parse(csv: String): LegacyParseResult = LegacyCsvParser.parse(csv.encodeToByteArray())

    @Test
    fun bomOnlyFileYieldsEmptyResultWithoutErrors() {
        val result = parse("\uFEFF")
        assertTrue(result.data.operations.isEmpty())
        assertTrue(result.data.otherExpenses.isEmpty())
        assertTrue(result.data.parts.isEmpty())
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun bomIsStrippedBeforeSectionDetection() {
        val result = parse("\uFEFFСервис\n$serviceHeader\n01.01.2024 10:00;100;ТО;Тест;;;100;;\n")
        assertEquals(1, result.data.operations.size)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun malformedQuotedFieldIsReportedNotThrown() {
        val result = parse("Сервис\n$serviceHeader\n01.01.2024 10:00;100;ТО;Тест;\"незакрытая кавычка")
        assertEquals(0, result.data.operations.size)
        assertEquals(1, result.errors.size)
        assertEquals("Сервис", result.errors[0].section)
        assertTrue(result.errors[0].reason.contains("Unterminated"))
    }

    @Test
    fun unknownSectionTitleProducesError() {
        val result = parse("Заправки\n")
        assertEquals(1, result.errors.size)
        assertTrue(result.errors[0].reason.contains("Unknown section"))
    }

    @Test
    fun rowOutsideAnySectionProducesError() {
        val result = parse("01.01.2024;ТО;Тест\n")
        assertEquals(1, result.errors.size)
        assertTrue(result.errors[0].reason.contains("outside"))
        assertTrue(result.data.operations.isEmpty())
    }

    @Test
    fun badNumericCellProducesErrorForRow() {
        val result = parse("Сервис\n$serviceHeader\n01.01.2024 10:00;много;ТО;Тест;;;;0;;\n")
        assertTrue(result.data.operations.isEmpty())
        assertEquals(1, result.errors.size)
        assertTrue(result.errors[0].reason.contains("Пробег"))
    }

    @Test
    fun badDateCellProducesErrorForRow() {
        val result = parse("Сервис\n$serviceHeader\n32.13.2024;100;ТО;Тест;;;;0;;\n")
        assertTrue(result.data.operations.isEmpty())
        assertEquals(1, result.errors.size)
        assertTrue(result.errors[0].reason.contains("Дата"))
    }

    @Test
    fun totalsAndBlankRowsAreSkippedSilently() {
        val csv =
            "Сервис\n$serviceHeader\n" +
                ";;;;;;;50;;\n" +
                "\n" +
                "01.01.2024 10:00;100;ТО;Тест;;;50;;\n"
        val result = parse(csv)
        assertEquals(1, result.data.operations.size)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun unrecognizedHeaderRowProducesError() {
        val result = parse("Сервис\nA;B;C\n")
        assertTrue(result.data.operations.isEmpty())
        assertTrue(result.errors.isNotEmpty())
        assertTrue(result.errors[0].reason.contains("header"))
    }

    @Test
    fun lexerHandlesEscapedQuotesAndDelimitersInQuotedFields() {
        val csv = "Сервис\n$serviceHeader\n01.01.2024 10:00;;Другое;Т;\"a\"\"b;c\nd\";;;7;;\n"
        val result = parse(csv)
        assertEquals(1, result.data.operations.size)
        assertEquals("a\"b;c\nd", result.data.operations[0].details)
        assertEquals(7L, result.data.operations[0].totalCost)
    }
}
