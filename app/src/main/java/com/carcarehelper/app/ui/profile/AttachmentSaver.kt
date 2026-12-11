package com.carcarehelper.app.ui.profile

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A document copied into app-private storage, ready to be registered in the DB. */
data class SavedAttachment(
    /** Relative path within the app files dir, e.g. "attachments/doc-sts-1700000000000.jpg". */
    val fileName: String,
    val mimeType: String,
)

/**
 * Copies a picked document (photo picker / SAF uri) into the app's private
 * files dir. Kept behind an interface so screens and ViewModels can be tested
 * with a stub instead of the system pickers.
 */
fun interface AttachmentSaver {
    /**
     * Copies the stream behind [uri] into `filesDir/attachments/` under the name
     * `<prefix>-<epoch millis>.<extension>`. [mimeType] overrides the resolver's
     * type when non-null (pickers do not always report one) — pass null to let
     * the resolver decide. Returns null when the stream cannot be opened or
     * copied; callers show an error.
     */
    suspend fun save(
        uri: Uri,
        prefix: String,
        mimeType: String?,
    ): SavedAttachment?
}

/** Real [AttachmentSaver] writing into the app's private storage — no permissions needed. */
class FileAttachmentSaver(
    private val context: Context,
) : AttachmentSaver {
    override suspend fun save(
        uri: Uri,
        prefix: String,
        mimeType: String?,
    ): SavedAttachment? =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            // Unreadable uris/streams yield null — the UI shows an error.
            runCatching {
                val type = (mimeType ?: resolver.getType(uri)) ?: FALLBACK_MIME
                resolver.openInputStream(uri)?.use { input ->
                    val attachmentsDir = File(context.filesDir, ATTACHMENTS_DIR)
                    attachmentsDir.mkdirs()
                    val fileName =
                        "$ATTACHMENTS_DIR/$prefix-${System.currentTimeMillis()}.${extensionOf(type)}"
                    File(context.filesDir, fileName).outputStream().use { output ->
                        input.copyTo(output)
                    }
                    SavedAttachment(fileName = fileName, mimeType = type)
                }
            }.getOrNull()
        }

    private fun extensionOf(mime: String): String =
        when (mime.lowercase()) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/heic", "image/heif" -> "heic"
            "application/pdf" -> "pdf"
            else -> "bin"
        }

    private companion object {
        const val ATTACHMENTS_DIR = "attachments"
        const val FALLBACK_MIME = "application/octet-stream"
    }
}

/** Prefix of СТС registration-certificate photos attached to a vehicle. */
const val STS_ATTACHMENT_PREFIX = "doc-sts"

/** Prefix of policy documents attached to an insurance row. */
fun insuranceAttachmentPrefix(insuranceId: Long): String = "insurance-$insuranceId"
