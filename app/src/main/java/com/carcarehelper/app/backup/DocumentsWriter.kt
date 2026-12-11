package com.carcarehelper.app.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException
import java.io.OutputStream

/**
 * Minimal write surface over a SAF documents tree (the folder the user picked
 * with ACTION_OPEN_DOCUMENT_TREE — e.g. in Google Drive). All methods do
 * blocking I/O; call them from Dispatchers.IO. Kept behind an interface so the
 * backup logic is testable with an in-memory double.
 */
interface DocumentsWriter {
    /** Display names of the documents currently in the folder. */
    fun listNames(): List<String>

    /**
     * Writes [name] into the folder. When a document with that display name
     * already exists, its document Uri is opened in truncate mode — plain
     * createDocument would silently suffix "(1)" and litter the folder —
     * otherwise the document is created first. The stream is closed here; the
     * [write] callback only fills it.
     */
    fun overwriteOrCreate(
        name: String,
        mimeType: String,
        write: (OutputStream) -> Unit,
    )

    /** Deletes the document called [name]; false when there is no such document. */
    fun delete(name: String): Boolean
}

/**
 * [DocumentsWriter] over a persisted SAF tree grant. No permissions beyond the
 * grant itself are involved, so this stays thin on purpose: real SAF provider
 * behavior is verified on a device (see docs/product.md §10a).
 */
class SafDocumentsWriter(
    context: Context,
    private val treeUri: Uri,
) : DocumentsWriter {
    private val resolver = context.applicationContext.contentResolver
    private val treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
    private val parentDocumentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocumentId)

    override fun listNames(): List<String> = queryNameByDocumentId().keys.toList()

    override fun overwriteOrCreate(
        name: String,
        mimeType: String,
        write: (OutputStream) -> Unit,
    ) {
        val existingDocumentId = queryNameByDocumentId()[name]
        val targetUri =
            if (existingDocumentId != null) {
                DocumentsContract.buildDocumentUriUsingTree(treeUri, existingDocumentId)
            } else {
                DocumentsContract.createDocument(resolver, parentDocumentUri, mimeType, name)
                    ?: throw IOException("SAF createDocument returned null for \"$name\"")
            }
        val output =
            resolver.openOutputStream(targetUri, WRITE_MODE)
                ?: throw IOException("Cannot open document \"$name\" for writing")
        output.use(write)
    }

    override fun delete(name: String): Boolean {
        val documentId = queryNameByDocumentId()[name] ?: return false
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        return DocumentsContract.deleteDocument(resolver, documentUri)
    }

    private fun queryNameByDocumentId(): Map<String, String> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocumentId)
        val result = mutableMapOf<String, String>()
        val cursor =
            resolver.query(childrenUri, PROJECTION, null, null, null)
                ?: throw IOException("SAF provider query returned null for $childrenUri")
        cursor.use {
            while (it.moveToNext()) {
                result[it.getString(NAME_INDEX)] = it.getString(DOCUMENT_ID_INDEX)
            }
        }
        return result
    }

    private companion object {
        val PROJECTION =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            )
        const val DOCUMENT_ID_INDEX = 0
        const val NAME_INDEX = 1
        const val WRITE_MODE = "w"
    }
}
