package com.carcarehelper.app.data.export

/**
 * Minimal text output the CSV writers append their rows to — the commonMain
 * replacement for `java.io.Writer` (JVM callers adapt one through its
 * `write(String)` method, e.g. `CsvWriter { out.write(it) }`).
 */
fun interface CsvWriter {
    fun write(text: String)
}
