@file:Suppress("InvalidPackageDeclaration")

// `import` is a hard Kotlin keyword, so the package segment is `importing`
// while the directory keeps the mandated `data/import` name; the detekt
// package-to-folder rule is suppressed for that reason only.

package com.carcarehelper.app.data.importing

/**
 * One logical CSV record: raw (untrimmed) fields plus the 1-based line number
 * where the record starts in the source text.
 */
internal class CsvRecord(
    val fields: List<String>,
    val startLine: Int,
    val unterminatedQuote: Boolean,
)

/**
 * Character-level lexer for the legacy `;`-delimited CSV dialect. Quoted
 * fields (`"..."`) may span multiple lines and contain `;`; `""` inside a
 * quoted field is a literal quote. Never throws: a record whose closing quote
 * is missing at EOF is returned with [CsvRecord.unterminatedQuote] set so the
 * caller can report it as a parse error.
 */
internal object CsvLexer {
    private const val DELIMITER = ';'
    private const val QUOTE = '"'

    fun tokenize(text: String): List<CsvRecord> {
        val lexer = Lexer(text)
        lexer.run()
        return lexer.records
    }

    /** Mutable single-pass state machine over the source text. */
    private class Lexer(
        private val text: String,
    ) {
        val records = mutableListOf<CsvRecord>()
        private var fields = mutableListOf<String>()
        private val field = StringBuilder()
        private var line = 1
        private var recordStart = 1
        private var inQuotes = false
        private var fieldStarted = false
        private var i = 0

        fun run() {
            while (i < text.length) {
                if (inQuotes) readQuoted() else readUnquoted()
            }
            if (inQuotes || field.isNotEmpty() || fields.isNotEmpty()) pushRecord(inQuotes)
        }

        private fun readQuoted() {
            while (i < text.length) {
                val c = text[i]
                if (c == QUOTE && i + 1 < text.length && text[i + 1] == QUOTE) {
                    field.append(QUOTE) // escaped quote
                    i += 2
                } else if (c == QUOTE) {
                    inQuotes = false
                    i++
                    return
                } else {
                    if (c == '\n') line++
                    field.append(c)
                    i++
                }
            }
        }

        private fun readUnquoted() {
            val c = text[i]
            when {
                c == QUOTE && !fieldStarted -> {
                    inQuotes = true
                    fieldStarted = true
                    i++
                }
                c == DELIMITER -> {
                    fields.add(field.toString())
                    field.setLength(0)
                    fieldStarted = false
                    i++
                }
                c == '\n' || c == '\r' -> endRecord(c)
                else -> {
                    field.append(c)
                    fieldStarted = true
                    i++
                }
            }
        }

        private fun endRecord(separator: Char) {
            // A quoted field keeps its CR/LF verbatim; outside quotes CRLF is one separator.
            if (separator == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
            fields.add(field.toString())
            records.add(CsvRecord(fields, recordStart, unterminatedQuote = false))
            fields = mutableListOf()
            field.setLength(0)
            fieldStarted = false
            line++
            recordStart = line
            i++
        }

        private fun pushRecord(unterminatedQuote: Boolean) {
            fields.add(field.toString())
            records.add(CsvRecord(fields, recordStart, unterminatedQuote))
        }
    }
}
