@file:Suppress("InvalidPackageDeclaration")

// `import` is a hard Kotlin keyword, so the package segment is `importing`
// while the directory keeps the mandated `data/import` name; the detekt
// package-to-folder rule is suppressed for that reason only.

package com.carcarehelper.app.data.importing

/**
 * Tolerant parser for the legacy CSV export: a UTF-8 (BOM-prefixed) file
 * with three `;`-delimited sections (`Сервис`, `Другие расходы`, `Детали`),
 * quoted multiline fields and per-section totals rows. Bad rows are
 * reported in [LegacyParseResult.errors] instead of aborting; section
 * titles, header rows, blank lines and totals rows (date and name cells
 * both empty) are skipped silently.
 */
object LegacyCsvParser {
    private const val BOM = "\uFEFF"

    /** Takes the raw file bytes (java.io.InputStream was JVM-only; callers decode). */
    fun parse(input: ByteArray): LegacyParseResult {
        val text = input.decodeToString().removePrefix(BOM)
        val sink = ParseSink()
        for (record in CsvLexer.tokenize(text)) sink.accept(record)
        return LegacyParseResult(LegacyImportData(sink.operations, sink.expenses, sink.parts), sink.errors)
    }

    /** Maps column names to indices and locates the unnamed trailing status column. */
    private class HeaderLayout(
        val byName: Map<String, Int>,
        val statusIndex: Int?,
    )

    /** Accumulates parsed rows, errors and section state while walking the records. */
    private class ParseSink {
        val operations = mutableListOf<LegacyOperation>()
        val expenses = mutableListOf<LegacyExpense>()
        val parts = mutableListOf<LegacyPart>()
        val errors = mutableListOf<LegacyParseError>()
        private var section: String? = null
        private var layout: HeaderLayout? = null

        private val serviceColumns =
            listOf(
                "Дата",
                "Пробег",
                "Вид сервиса",
                "Название",
                "Виды работ и детали",
                "Стоимость деталей",
                "Стоимость работ",
                "Сумма",
                "Место",
                "Комментарий",
            )
        private val expenseColumns = listOf("Дата", "Пробег", "Название", "Сумма", "Место", "Комментарий")
        private val partColumns =
            listOf(
                "Дата установки",
                "Пробег",
                "Категория",
                "Название",
                "Номер",
                "Оригинальный номер",
                "Производитель",
                "Цена",
                "Кол-во",
                "Сумма",
                "Описание",
                "Место",
                "Комментарий",
                "Износ",
                "Замена",
                "Снято",
            )

        fun accept(record: CsvRecord) {
            val line = record.startLine
            if (record.unterminatedQuote) {
                errors += LegacyParseError(line, section ?: LegacySections.UNKNOWN, "Unterminated quoted field")
                return
            }
            val fields = record.fields
            if (fields.size == 1) {
                handleSectionTitle(fields[0].trim(), line)
            } else {
                handleDataRow(fields, line)
            }
        }

        private fun handleSectionTitle(
            title: String,
            line: Int,
        ) {
            if (title.isEmpty()) return // blank separator line — keep the current section
            section =
                when (title) {
                    LegacySections.SERVICE -> LegacySections.SERVICE
                    LegacySections.EXPENSES -> LegacySections.EXPENSES
                    LegacySections.PARTS -> LegacySections.PARTS
                    else -> {
                        errors +=
                            LegacyParseError(line, LegacySections.UNKNOWN, "Unknown section title '$title'")
                        null
                    }
                }
            layout = null
        }

        private fun handleDataRow(
            fields: List<String>,
            line: Int,
        ) {
            val current = section
            if (current == null) {
                errors += LegacyParseError(line, LegacySections.UNKNOWN, "Row outside of any section")
                return
            }
            val currentLayout = layout
            if (currentLayout == null) {
                handleHeader(fields, current, line)
            } else {
                dispatchRow(fields, currentLayout, current, line)
            }
        }

        private fun handleHeader(
            fields: List<String>,
            sectionTitle: String,
            line: Int,
        ) {
            layout = readHeader(fields, sectionTitle)
            if (layout == null) {
                errors += LegacyParseError(line, sectionTitle, "Unrecognized header row")
            }
        }

        private fun dispatchRow(
            fields: List<String>,
            rowLayout: HeaderLayout,
            sectionTitle: String,
            line: Int,
        ) {
            val row = RowCursor(fields, rowLayout.byName, rowLayout.statusIndex)
            try {
                when (sectionTitle) {
                    LegacySections.SERVICE -> parseOperationRow(row, line)?.let(operations::add)
                    LegacySections.EXPENSES -> parseExpenseRow(row, line)?.let(expenses::add)
                    else -> parsePartRow(row, line)?.let(parts::add)
                }
            } catch (failure: RowFailure) {
                errors += LegacyParseError(line, sectionTitle, failure.message ?: "Malformed row")
            }
        }

        private fun readHeader(
            fields: List<String>,
            sectionTitle: String,
        ): HeaderLayout? {
            val byName = mutableMapOf<String, Int>()
            fields.forEachIndexed { index, raw ->
                val name = raw.trim()
                // getOrPut, not MutableMap.putIfAbsent: the JDK default method
                // does not exist on Kotlin/Native (first-wins either way).
                if (name.isNotEmpty()) byName.getOrPut(name) { index }
            }
            val required =
                when (sectionTitle) {
                    LegacySections.SERVICE -> serviceColumns
                    LegacySections.EXPENSES -> expenseColumns
                    else -> partColumns
                }
            if (!byName.keys.containsAll(required)) return null
            val statusIndex =
                when {
                    sectionTitle != LegacySections.PARTS -> null
                    fields.last().isBlank() -> fields.size - 1 // trailing `;` opens an unnamed status column
                    else -> fields.size // header has no trailing cell, but data rows may still carry one
                }
            return HeaderLayout(byName, statusIndex)
        }

        private fun parseOperationRow(
            row: RowCursor,
            line: Int,
        ): LegacyOperation? {
            if (row.cell("Дата").isEmpty() && row.cell("Название").isEmpty()) return null // totals row
            return LegacyOperation(
                dateTime = row.localDateTime("Дата"),
                odometerKm = row.int("Пробег"),
                serviceType = required(row.cell("Вид сервиса"), "Вид сервиса"),
                title = required(row.cell("Название"), "Название"),
                details = row.text("Виды работ и детали"),
                partsCost = row.long("Стоимость деталей"),
                laborCost = row.long("Стоимость работ"),
                totalCost = row.long("Сумма"),
                place = row.text("Место"),
                comment = row.text("Комментарий"),
                lineNumber = line,
            )
        }

        private fun parseExpenseRow(
            row: RowCursor,
            line: Int,
        ): LegacyExpense? {
            if (row.cell("Дата").isEmpty() && row.cell("Название").isEmpty()) return null // totals row
            return LegacyExpense(
                dateTime = row.localDateTime("Дата"),
                odometerKm = row.int("Пробег"),
                title = required(row.cell("Название"), "Название"),
                amount = row.long("Сумма"),
                place = row.text("Место"),
                comment = row.text("Комментарий"),
                lineNumber = line,
            )
        }

        private fun parsePartRow(
            row: RowCursor,
            line: Int,
        ): LegacyPart? {
            if (row.cell("Дата установки").isEmpty() && row.cell("Название").isEmpty()) return null // totals row
            return LegacyPart(
                installedDate =
                    row.localDate("Дата установки")
                        ?: throw RowFailure("Missing required column 'Дата установки'"),
                odometerKm = row.int("Пробег"),
                category = required(row.cell("Категория"), "Категория"),
                name = required(row.cell("Название"), "Название"),
                number = row.text("Номер"),
                oemNumber = row.text("Оригинальный номер"),
                manufacturer = row.text("Производитель"),
                price = row.long("Цена"),
                quantity = row.int("Кол-во"),
                total = row.long("Сумма"),
                description = row.text("Описание"),
                place = row.text("Место"),
                comment = row.text("Комментарий"),
                wear = row.text("Износ"),
                replaceHint = row.text("Замена"),
                removedDate = row.localDate("Снято"),
                status = required(row.status(), "Статус"),
                lineNumber = line,
            )
        }

        private fun required(
            value: String,
            column: String,
        ): String = if (value.isEmpty()) throw RowFailure("Missing required column '$column'") else value
    }
}
