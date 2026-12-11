package com.carcarehelper.app.ui.profile

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.AttachmentEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Alpha of the full-screen scrim behind the viewed content. */
private const val SCRIM_ALPHA = 0.9f

/** Extra resolution factor for PDF page bitmaps (render points → sharper pixels). */
private const val PDF_BITMAP_SCALE = 2

/**
 * Full-screen in-app viewer for one attachment, opened by tapping its
 * [AttachmentThumb] (the Android counterpart of iOS QuickLook). Images are
 * decoded from app-private storage, PDFs are rendered page-by-page with
 * [PdfRenderer], anything else falls back to the file name. A tap on the dark
 * scrim or the close button dismisses the dialog; there are no intents, no
 * FileProvider and no new permissions — the local-only app reads its own
 * files directly.
 */
@Composable
internal fun AttachmentViewerDialog(
    attachment: AttachmentEntity,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
                    .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            when {
                attachment.mimeType.startsWith("image/") -> ViewerImage(attachment)
                attachment.mimeType == "application/pdf" -> ViewerPdf(attachment)
                else -> ViewerFileName(attachment)
            }
            ViewerCloseButton(
                onDismiss = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

/** The attachment's image decoded at roughly screen size, or the file name when undecodable. */
@Composable
private fun ViewerImage(
    attachment: AttachmentEntity,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val maxDimensionPx =
        with(LocalDensity.current) {
            maxOf(
                LocalConfiguration.current.screenWidthDp,
                LocalConfiguration.current.screenHeightDp,
            ).dp.roundToPx()
        }
    val bitmap =
        remember(attachment.id, attachment.fileName, maxDimensionPx) {
            decodeScaledBitmap(
                file = File(context.filesDir, attachment.fileName),
                maxDimensionPx = maxDimensionPx,
            )
        }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = File(attachment.fileName).name,
            contentScale = ContentScale.Fit,
            modifier = modifier.fillMaxSize().padding(16.dp),
        )
    } else {
        ViewerFileName(attachment, modifier)
    }
}

/**
 * The attachment's PDF: pages swipe horizontally and each renders into a
 * double-resolution bitmap off the main thread. The renderer stays open for
 * the dialog's lifetime — closed when the viewer leaves composition or the
 * attachment changes. A file that cannot be opened degrades to the file name.
 */
@Composable
private fun ViewerPdf(
    attachment: AttachmentEntity,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var session by remember(attachment.id, attachment.fileName) { mutableStateOf<PdfSession?>(null) }
    var failed by remember(attachment.id, attachment.fileName) { mutableStateOf(false) }
    LaunchedEffect(attachment.id, attachment.fileName) {
        // NonCancellable: the renderer is either opened completely or not at
        // all, so the finally below always has a fully owned session to close.
        val opened =
            withContext(NonCancellable + Dispatchers.IO) {
                openPdfSession(File(context.filesDir, attachment.fileName))
            }
        if (opened == null) {
            failed = true
        } else {
            session = opened
        }
        try {
            awaitCancellation()
        } finally {
            opened?.close()
        }
    }
    val currentSession = session
    when {
        currentSession != null -> PdfPager(session = currentSession, modifier = modifier)
        failed -> ViewerFileName(attachment, modifier)
        else ->
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
    }
}

/** Swipeable pages with a "page N of M" caption under them. */
@Composable
private fun PdfPager(
    session: PdfSession,
    modifier: Modifier = Modifier,
) {
    val pageCount = session.renderer.pageCount
    Column(
        modifier = modifier.fillMaxSize().padding(vertical = 48.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val pagerState = rememberPagerState(pageCount = { pageCount })
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { pageIndex ->
            PdfPageImage(
                session = session,
                pageIndex = pageIndex,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(
            text = "${pagerState.currentPage + 1} / $pageCount",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White,
        )
    }
}

/** One rendered PDF page; the bitmap is produced off the main thread. */
@Composable
private fun PdfPageImage(
    session: PdfSession,
    pageIndex: Int,
    modifier: Modifier = Modifier,
) {
    val rendered by produceState<Bitmap?>(initialValue = null, session, pageIndex) {
        value = renderPdfPage(session, pageIndex)
    }
    val bitmap = rendered
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier.fillMaxSize(),
        )
    } else {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Color.White)
        }
    }
}

/** Centered file name for attachments that cannot be rendered in-app. */
@Composable
private fun ViewerFileName(
    attachment: AttachmentEntity,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = File(attachment.fileName).name,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White,
        )
    }
}

/** Top-end close affordance; a tap on the scrim dismisses too. */
@Composable
private fun ViewerCloseButton(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(onClick = onDismiss, modifier = modifier) {
        Icon(
            imageVector = Icons.Filled.Close,
            contentDescription = stringResource(R.string.action_close),
            tint = Color.White,
        )
    }
}

/** Owns an open [PdfRenderer]; closed once the viewer no longer shows the file. */
private class PdfSession(
    val renderer: PdfRenderer,
) {
    fun close() {
        // The renderer owns the descriptor it was opened with and closes it.
        runCatching { renderer.close() }
    }
}

/**
 * Opens [file] as a PDF, taking ownership of its descriptor; null when the
 * file is missing or unreadable — a broken document must never crash the
 * viewer. Catches [Throwable] so even a missing PdfRenderer backend (as in
 * the JVM-only test environment) degrades to the file-name fallback.
 * Blocking — call off the main thread.
 */
private fun openPdfSession(file: File): PdfSession? =
    try {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            PdfSession(PdfRenderer(descriptor))
        } catch (_: Throwable) {
            runCatching { descriptor.close() }
            null
        }
    } catch (_: Throwable) {
        null
    }

/** Renders page [pageIndex] at double resolution; null when the page cannot be rendered. */
private suspend fun renderPdfPage(
    session: PdfSession,
    pageIndex: Int,
): Bitmap? =
    // PdfRenderer is not thread-safe; serialize the renders (adjacent pager
    // pages can compose at the same time during a swipe).
    renderMutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val page = session.renderer.openPage(pageIndex)
                try {
                    val bitmap =
                        Bitmap.createBitmap(
                            page.width * PDF_BITMAP_SCALE,
                            page.height * PDF_BITMAP_SCALE,
                            Bitmap.Config.ARGB_8888,
                        )
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                } finally {
                    runCatching { page.close() }
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

private val renderMutex = Mutex()
