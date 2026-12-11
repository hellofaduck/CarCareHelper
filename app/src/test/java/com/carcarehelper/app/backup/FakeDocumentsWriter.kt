package com.carcarehelper.app.backup

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * In-memory [DocumentsWriter] double: keeps the folder contents as name ->
 * bytes, records every write's mode (created vs overwritten) and every delete
 * so tests can assert the overwrite-through-document-uri rotation behavior.
 */
class FakeDocumentsWriter(
    initialNames: List<String> = emptyList(),
) : DocumentsWriter {
    enum class Mode { CREATED, OVERWRITTEN }

    class Write(
        val name: String,
        val mode: Mode,
        val mimeType: String,
        val bytes: ByteArray,
    )

    val files: MutableMap<String, ByteArray> =
        mutableMapOf<String, ByteArray>().apply {
            initialNames.forEach { put(it, ByteArray(0)) }
        }
    val writes = mutableListOf<Write>()
    val deletedNames = mutableListOf<String>()

    override fun listNames(): List<String> = files.keys.toList()

    override fun overwriteOrCreate(
        name: String,
        mimeType: String,
        write: (OutputStream) -> Unit,
    ) {
        val mode = if (files.containsKey(name)) Mode.OVERWRITTEN else Mode.CREATED
        val bytes =
            ByteArrayOutputStream().use { output ->
                write(output)
                output.toByteArray()
            }
        files[name] = bytes
        writes += Write(name, mode, mimeType, bytes)
    }

    override fun delete(name: String): Boolean {
        deletedNames += name
        return files.remove(name) != null
    }

    fun bytesOf(name: String): ByteArray = files.getValue(name)
}
