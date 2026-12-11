package com.carcarehelper.app.ui.profile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.CarCareApp
import com.carcarehelper.app.data.db.entity.AttachmentEntity
import com.carcarehelper.app.data.repository.AttachmentRepository
import java.io.File

/** Provides the real file-backed saver bound to the app context. */
@Composable
internal fun rememberFileAttachmentSaver(): AttachmentSaver {
    val context = LocalContext.current
    return remember { FileAttachmentSaver(context.applicationContext) }
}

/** Removes an attachment file from app-private storage; returns false when there is none. */
fun interface AttachmentFileRemover {
    fun delete(fileName: String): Boolean
}

/** Attachment storage collaborators bundled for screen-level injection. */
class VehicleAttachments(
    val repository: AttachmentRepository,
    val saver: AttachmentSaver,
    val fileRemover: AttachmentFileRemover = AttachmentFileRemover { false },
)

/** Real attachment repository + file saver bound to the app container. */
@Composable
internal fun rememberVehicleAttachments(): VehicleAttachments {
    val context = LocalContext.current.applicationContext
    return VehicleAttachments(
        repository = (context as CarCareApp).container.attachmentRepository,
        saver = rememberFileAttachmentSaver(),
        fileRemover = AttachmentFileRemover { fileName -> File(context.filesDir, fileName).delete() },
    )
}

/**
 * Small inline preview of an attachment. Images are decoded scaled-down
 * straight from app-private storage; anything else (PDF, unknown) falls back
 * to the file name. No manifest/FileProvider changes are involved.
 *
 * When [onClick] is set the whole thumb is tappable — the profile and the
 * insurance form open [AttachmentViewerDialog] through it.
 */
@Composable
internal fun AttachmentThumb(
    attachment: AttachmentEntity,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val isImage = attachment.mimeType.startsWith("image/")
    val bitmap =
        if (isImage) {
            remember(attachment.id, attachment.fileName) {
                decodeScaledBitmap(
                    file = File(context.filesDir, attachment.fileName),
                    maxDimensionPx = MAX_THUMB_DIMENSION,
                )
            }
        } else {
            null
        }
    val clickModifier =
        if (onClick != null) {
            Modifier.clickable(onClick = onClick)
        } else {
            Modifier
        }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = File(attachment.fileName).name,
            contentScale = ContentScale.Crop,
            modifier =
                modifier
                    .then(clickModifier)
                    .clip(RoundedCornerShape(8.dp))
                    .padding(2.dp),
        )
    } else {
        Text(
            text = File(attachment.fileName).name,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.then(clickModifier).padding(2.dp),
        )
    }
}

/** Decodes [file] at a fraction of the original size; null when undecodable. */
internal fun decodeScaledBitmap(
    file: File,
    maxDimensionPx: Int,
): Bitmap? =
    if (!file.exists()) {
        null
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            val options =
                BitmapFactory.Options().apply {
                    inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxDimensionPx)
                }
            BitmapFactory.decodeFile(file.absolutePath, options)
        }
    }

/** Largest power-of-two sample size that keeps both dimensions >= [maxDimensionPx]. */
private fun sampleSizeFor(
    width: Int,
    height: Int,
    maxDimensionPx: Int,
): Int {
    var sampleSize = 1
    while (width / (sampleSize * 2) >= maxDimensionPx || height / (sampleSize * 2) >= maxDimensionPx) {
        sampleSize *= 2
    }
    return sampleSize
}

private const val MAX_THUMB_DIMENSION = 512
