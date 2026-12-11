package com.carcarehelper.app.ui.profile

import android.net.Uri
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Unit tests for the real [FileAttachmentSaver]: bytes picked from a content
 * uri must land under `filesDir/attachments/` with a stable name and mime
 * type. The stream is stubbed via Robolectric's shadow ContentResolver.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AttachmentSaverTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun save_copiesStreamIntoAttachmentsDirectory() =
        runTest {
            val uri = Uri.parse("content://media/images/sts")
            val bytes = byteArrayOf(1, 2, 3, 4)
            shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))

            val saved = FileAttachmentSaver(context).save(uri, prefix = "doc-sts", mimeType = "image/jpeg")

            assertNotNull(saved)
            assertEquals("image/jpeg", saved!!.mimeType)
            assertTrue(
                "unexpected name: ${saved.fileName}",
                saved.fileName.matches(Regex("attachments/doc-sts-\\d+\\.jpg")),
            )
            val file = File(context.filesDir, saved.fileName)
            assertTrue(file.exists())
            assertArrayEquals(bytes, file.readBytes())
        }

    @Test
    fun save_fallsBackToGenericMimeAndExtension() =
        runTest {
            // Unknown authority: the resolver reports no type, so the saver
            // falls back to a generic mime and extension.
            val uri = Uri.parse("content://test/images/unknown")
            shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(byteArrayOf(7)))

            val saved = FileAttachmentSaver(context).save(uri, prefix = "insurance-1", mimeType = null)

            assertNotNull(saved)
            assertEquals("application/octet-stream", saved!!.mimeType)
            assertTrue(saved.fileName.endsWith(".bin"))
        }

    @Test
    fun save_returnsNull_whenStreamCannotBeOpened() =
        runTest {
            val uri = Uri.parse("content://media/images/missing")

            val saved = FileAttachmentSaver(context).save(uri, prefix = "doc-sts", mimeType = null)

            assertNull(saved)
            assertTrue(File(context.filesDir, "attachments").list().isNullOrEmpty())
        }
}
