package com.carcarehelper.app.ui.profile

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.carcarehelper.app.data.db.entity.AttachmentEntity
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

/**
 * The full-screen attachment viewer: the close button dismisses, unknown mime
 * types fall back to the file name, images decode from app-private storage,
 * and an unreadable PDF degrades to the file name instead of crashing. Real
 * PDF page rendering needs the native PdfRenderer backend, which Robolectric
 * does not provide — that path is covered by the graceful-degradation test
 * plus the emulator check.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AttachmentViewerTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun closeButton_dismissesTheDialog() {
        var visible by mutableStateOf(true)
        composeRule.setContent {
            CarCareHelperTheme {
                if (visible) {
                    AttachmentViewerDialog(
                        attachment =
                            attachment(
                                fileName = "attachments/notes.txt",
                                mimeType = "application/octet-stream",
                            ),
                        onDismiss = { visible = false },
                    )
                }
            }
        }
        waitUntilShown("notes.txt")

        composeRule.onNodeWithContentDescription("Close").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("notes.txt").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("notes.txt").assertDoesNotExist()
    }

    @Test
    fun unknownMimeType_showsTheFileName() {
        composeRule.setContent {
            CarCareHelperTheme {
                AttachmentViewerDialog(
                    attachment =
                        attachment(
                            fileName = "attachments/receipt.bin",
                            mimeType = "application/octet-stream",
                        ),
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("receipt.bin").assertIsDisplayed()
    }

    @Test
    fun imageAttachment_rendersTheDecodedImage() {
        val fileName = "attachments/viewer-test-image.png"
        writeTestPng(fileName)
        composeRule.setContent {
            CarCareHelperTheme {
                AttachmentViewerDialog(
                    attachment = attachment(fileName = fileName, mimeType = "image/png"),
                    onDismiss = {},
                )
            }
        }

        // The Image branch carries the file name as its content description.
        composeRule.onNodeWithContentDescription("viewer-test-image.png").assertIsDisplayed()
    }

    @Test
    fun unreadablePdf_fallsBackToTheFileName_withoutCrashing() {
        // Garbage bytes: PdfRenderer cannot open it (and under Robolectric
        // there is no native PDF backend at all) — the viewer must degrade
        // gracefully to the file-name fallback.
        val fileName = "attachments/broken-policy.pdf"
        writeFileBytes(fileName, byteArrayOf(0x00, 0x01, 0x02, 0x03))
        composeRule.setContent {
            CarCareHelperTheme {
                AttachmentViewerDialog(
                    attachment = attachment(fileName = fileName, mimeType = "application/pdf"),
                    onDismiss = {},
                )
            }
        }

        waitUntilShown("broken-policy.pdf")
        composeRule.onNodeWithText("broken-policy.pdf").assertIsDisplayed()
    }

    /** Waits until [text] shows up in the (possibly still opening) dialog. */
    private fun waitUntilShown(text: String) {
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** Writes a small real PNG into app-private storage under [fileName]. */
    private fun writeTestPng(fileName: String) {
        val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.RED)
        val compressed =
            bitmap.compress(
                Bitmap.CompressFormat.PNG,
                100,
                FileOutputStream(file(fileName)),
            )
        assertTrue("PNG must compress for the viewer to decode it", compressed)
    }

    private fun writeFileBytes(
        fileName: String,
        bytes: ByteArray,
    ) {
        file(fileName).writeBytes(bytes)
    }

    private fun file(fileName: String): File {
        val file = File(RuntimeEnvironment.getApplication().filesDir, fileName)
        file.parentFile.mkdirs()
        return file
    }

    private fun attachment(
        fileName: String,
        mimeType: String,
    ): AttachmentEntity =
        AttachmentEntity(
            id = 1L,
            ownerType = AttachmentOwnerType.VEHICLE,
            ownerId = 1L,
            fileName = fileName,
            mimeType = mimeType,
            createdAtEpochDay = 20_100,
        )

    private companion object {
        const val TIMEOUT_MILLIS = 30_000L
    }
}
