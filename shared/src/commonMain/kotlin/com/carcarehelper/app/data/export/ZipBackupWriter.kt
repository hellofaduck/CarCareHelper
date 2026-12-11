package com.carcarehelper.app.data.export

/**
 * One named payload for [ZipBackupWriter.write] — e.g. a CSV table, the Room
 * DB file or an attachment. [open] is called lazily, exactly once, when the
 * entry is written; the payload travels to the [ZipSink] as a byte array.
 */
class NamedContent(
    val name: String,
    val open: () -> ByteArray,
)

/**
 * Entry names of the backup zip layout, shared by the writer and the restorer
 * so both sides agree on where the manifest, the Room db file and the
 * attachments live inside the archive.
 */
object BackupZipFormat {
    const val MANIFEST_ENTRY = "manifest.json"
    const val APP_NAME = "CarCareHelper"

    /** The Room database file: `database/carcare.db`. */
    const val DATABASE_ENTRY = "database/carcare.db"

    /** Attachment entries keep their path under filesDir: `attachments/<name>`. */
    const val ATTACHMENTS_PREFIX = "attachments/"
}

/**
 * Packs caller-provided content into a zip archive through a platform
 * [ZipSink] (commonMain itself knows no zip library — phase 2 wires the iOS
 * one in). The first entry is a small `manifest.json` describing the backup:
 * `{"app":"CarCareHelper","schemaVersion":1,"createdAtEpochMillis":...,
 * "files":[...]}`. The creation timestamp is a platform concern ("now" lives
 * outside commonMain), so callers pass it explicitly. [write] closes [sink]
 * when done.
 */
object ZipBackupWriter {
    private const val SCHEMA_VERSION = 1

    fun write(
        sink: ZipSink,
        contents: List<NamedContent>,
        createdAtEpochMillis: Long,
    ) {
        sink.entry(BackupZipFormat.MANIFEST_ENTRY, manifestJson(contents, createdAtEpochMillis).encodeToByteArray())
        for (content in contents) {
            sink.entry(content.name, content.open())
        }
        sink.close()
    }

    private fun manifestJson(
        contents: List<NamedContent>,
        createdAtEpochMillis: Long,
    ): String {
        val fileNames = contents.joinToString(",") { "\"${jsonEscape(it.name)}\"" }
        return "{\"app\":\"${BackupZipFormat.APP_NAME}\",\"schemaVersion\":$SCHEMA_VERSION," +
            "\"createdAtEpochMillis\":$createdAtEpochMillis,\"files\":[$fileNames]}"
    }

    private fun jsonEscape(value: String): String =
        buildString {
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    // "%04x".format is JVM-only — lowercase hex, zero-padded
                    // to 4 digits, reproduced for K/N with stdlib-only calls.
                    else ->
                        if (ch < ' ') {
                            append("\\u${ch.code.toString(16).padStart(4, '0')}")
                        } else {
                            append(ch)
                        }
                }
            }
        }
}
