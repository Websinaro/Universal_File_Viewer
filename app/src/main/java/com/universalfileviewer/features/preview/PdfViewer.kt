package com.universalfileviewer.features.preview

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.universalfileviewer.data.fileaccess.ReadOnlyAccess
import com.universalfileviewer.ui.components.ErrorPanel
import com.universalfileviewer.ui.components.InputDialog
import com.universalfileviewer.ui.components.LoadingBox
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private class PdfDoc(val pfd: ParcelFileDescriptor, val renderer: PdfRenderer) {
    /** PdfRenderer allows only one open page at a time. */
    val lock = Mutex()
    val pageCount: Int get() = renderer.pageCount
    var firstPageRatio = 1.414f // height / width, A4 until the first page is read

    fun close() {
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

private const val MAX_BITMAP_WIDTH = 2400
private const val MAX_BITMAP_HEIGHT = 6000
private val ZOOMS = listOf(1f, 1.5f, 2f, 3f)

/**
 * PDF page viewer using Android's PdfRenderer. The file is re-opened read-only ("r") from its
 * content URI because the renderer needs a seekable descriptor. Text search is not offered:
 * PdfRenderer cannot extract text.
 */
@Composable
fun PdfViewer(session: PreviewSession, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var doc by remember(session) { mutableStateOf<PdfDoc?>(null) }
    var error by remember(session) { mutableStateOf<String?>(null) }

    LaunchedEffect(session) {
        try {
            doc = withContext(Dispatchers.IO) {
                val pfd = context.contentResolver.openFileDescriptor(Uri.parse(session.metadata.uri), ReadOnlyAccess.MODE)
                    ?: throw java.io.IOException("The provider could not open the file")
                try {
                    val d = PdfDoc(pfd, PdfRenderer(pfd))
                    if (d.pageCount > 0) d.renderer.openPage(0).let { p ->
                        try { d.firstPageRatio = p.height.toFloat() / p.width.coerceAtLeast(1) } finally { p.close() }
                    }
                    d
                } catch (e: Exception) {
                    pfd.close()
                    throw e
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            error = "This PDF is password-protected. Encrypted PDFs cannot be rendered."
        } catch (e: Exception) {
            error = "The PDF could not be opened: ${e.message ?: e.javaClass.simpleName}. It may be damaged, or the storage provider may not allow seeking."
        }
    }
    DisposableEffect(doc) { val d = doc; onDispose { d?.close() } }

    val d = doc
    when {
        error != null -> ErrorPanel("Cannot show this PDF", error.orEmpty(), modifier)
        d == null -> LoadingBox("Opening PDF…", modifier)
        d.pageCount == 0 -> ErrorPanel("Empty PDF", "The document has no pages.", modifier)
        else -> PdfPages(d, modifier)
    }
}

@Composable
private fun PdfPages(doc: PdfDoc, modifier: Modifier) {
    var zoomIndex by remember(doc) { mutableStateOf(0) }
    val zoom = ZOOMS[zoomIndex]
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val hScroll = rememberScrollState()
    val density = LocalDensity.current.density
    var goToOpen by remember { mutableStateOf(false) }
    var goToError by remember { mutableStateOf<String?>(null) }
    val current by remember { derivedStateOf { listState.firstVisibleItemIndex + 1 } }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((i, z) in ZOOMS.withIndex()) {
                FilterChip(selected = i == zoomIndex, onClick = { zoomIndex = i }, label = { Text("${(z * 100).toInt()}%") })
            }
            OutlinedButton(onClick = { goToError = null; goToOpen = true }) { Text("Go to page") }
        }
        HorizontalDivider()
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)) {
            val pageWidth = maxWidth * zoom
            val targetPx = (pageWidth.value * density).toInt().coerceIn(200, MAX_BITMAP_WIDTH)
            val cache = remember(doc, targetPx) {
                PagedCache<Bitmap>(maxPages = 6) { index -> renderPage(doc, index.toInt(), targetPx) }
            }
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(count = doc.pageCount) { i ->
                    LaunchedEffect(i, targetPx) { cache.ensure(i.toLong()) }
                    val bmp = cache.get(i.toLong())
                    Box(Modifier.fillMaxWidth().horizontalScroll(hScroll)) {
                        val m = Modifier.width(pageWidth).background(Color.White)
                        if (bmp != null) {
                            Image(bmp.asImageBitmap(), contentDescription = "Page ${i + 1}", contentScale = ContentScale.FillWidth, modifier = m.aspectRatio(bmp.width.toFloat() / bmp.height))
                        } else {
                            Box(m.aspectRatio(1f / doc.firstPageRatio), contentAlignment = Alignment.Center) { Text("Page ${i + 1}", color = Color.Gray) }
                        }
                    }
                }
            }
            cache.error?.let {
                Text("Render error: $it", color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.align(Alignment.BottomCenter).background(MaterialTheme.colorScheme.errorContainer).fillMaxWidth().padding(8.dp))
            }
        }
        HorizontalDivider()
        Text(
            "Page ${minOf(current, doc.pageCount)} of ${doc.pageCount} · text search is not available for PDFs",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }

    if (goToOpen) {
        InputDialog(
            title = "Go to page", label = "Page number", numeric = true, error = goToError,
            onDismiss = { goToOpen = false },
            onConfirm = { input ->
                val n = input.trim().toIntOrNull()
                if (n == null || n < 1 || n > doc.pageCount) goToError = "Enter a page from 1 to ${doc.pageCount}"
                else { goToOpen = false; scope.launch { listState.scrollToItem(n - 1) } }
            },
        )
    }
}

private suspend fun renderPage(doc: PdfDoc, index: Int, targetWidthPx: Int): Bitmap = doc.lock.withLock {
    withContext(Dispatchers.IO) {
        val page = doc.renderer.openPage(index)
        try {
            var w = targetWidthPx
            var h = (w.toLong() * page.height / page.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
            if (h > MAX_BITMAP_HEIGHT) { w = (w.toLong() * MAX_BITMAP_HEIGHT / h).toInt().coerceAtLeast(1); h = MAX_BITMAP_HEIGHT }
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(AndroidColor.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
        } finally {
            page.close()
        }
    }
}
