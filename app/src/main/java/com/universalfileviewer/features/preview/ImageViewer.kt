package com.universalfileviewer.features.preview

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.ui.components.ErrorPanel
import com.universalfileviewer.ui.components.LoadingBox
import com.universalfileviewer.ui.util.formatCount
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** Forward-only stream over a [SafeByteReader]; lets BitmapFactory decode without loading the file. */
private class ReaderInputStream(private val reader: SafeByteReader) : InputStream() {
    private var pos = 0L
    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xFF
    }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (pos >= reader.size) return -1
        val data = reader.readRange(pos, minOf(len, 64 * 1024))
        if (data.isEmpty()) return -1
        System.arraycopy(data, 0, b, off, data.size)
        pos += data.size
        return data.size
    }
}

private class DecodedImage(val bitmap: Bitmap, val width: Int, val height: Int, val sampleSize: Int, val mime: String?)

private const val MAX_DECODE_DIMENSION = 3072

private fun decode(reader: SafeByteReader): DecodedImage? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ReaderInputStream(reader).use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > MAX_DECODE_DIMENSION || bounds.outHeight / sample > MAX_DECODE_DIMENSION) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = ReaderInputStream(reader).use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
    return DecodedImage(bmp, bounds.outWidth, bounds.outHeight, sample, bounds.outMimeType)
}

/** Zoomable, pannable image view. Large images are down-sampled to bound memory; animation shows the first frame. */
@Composable
fun ImageViewer(session: PreviewSession, modifier: Modifier = Modifier) {
    var result by remember(session) { mutableStateOf<DecodedImage?>(null) }
    var failed by remember(session) { mutableStateOf(false) }
    var error by remember(session) { mutableStateOf<String?>(null) }

    LaunchedEffect(session) {
        try {
            val d = runInterruptible(Dispatchers.IO) { decode(session.reader) }
            if (d == null) failed = true else result = d
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            error = "The image is too large to decode on this device."
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    val img = result
    when {
        error != null -> ErrorPanel("Could not decode the image", error.orEmpty(), modifier)
        failed -> ErrorPanel(
            "This device cannot decode the image",
            "The format is recognised but Android has no decoder for this variant (or the data is damaged). Use the Hex or Info tab.",
            modifier,
        )
        img == null -> LoadingBox("Decoding image…", modifier)
        else -> ZoomableImage(img, modifier)
    }
}

@Composable
private fun ZoomableImage(img: DecodedImage, modifier: Modifier) {
    var scale by remember(img) { mutableFloatStateOf(1f) }
    var offset by remember(img) { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }

    fun clamp(o: Offset, s: Float): Offset {
        val maxX = box.width * (s - 1f) / 2f
        val maxY = box.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    Column(modifier.fillMaxSize()) {
        Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { box = it }
                .pointerInput(img) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val s = (scale * zoom).coerceIn(1f, 12f)
                        scale = s
                        offset = clamp(offset + pan * s, s)
                    }
                }
                .pointerInput(img) {
                    detectTapGestures(onDoubleTap = {
                        if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 3f
                    })
                },
        ) {
            // Checkerboard shows transparency.
            Canvas(Modifier.fillMaxSize()) {
                val cell = 16.dp.toPx()
                val light = Color(0xFFCCCCCC); val dark = Color(0xFF999999)
                var y = 0f; var row = 0
                while (y < size.height) {
                    var x = 0f; var col = row
                    while (x < size.width) {
                        drawRect(if (col % 2 == 0) light else dark, Offset(x, y), Size(cell, cell))
                        x += cell; col++
                    }
                    y += cell; row++
                }
            }
            Image(
                bitmap = img.bitmap.asImageBitmap(), contentDescription = "Image preview",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer(
                    scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y,
                ),
            )
        }
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${formatCount(img.width.toLong())} × ${formatCount(img.height.toLong())} px · ${(scale * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                )
                val note = buildList {
                    img.mime?.let { add(it) }
                    if (img.sampleSize > 1) add("shown at 1/${img.sampleSize} resolution")
                    if (img.mime == "image/gif") add("first frame only")
                }.joinToString(" · ")
                if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = { scale = 1f; offset = Offset.Zero }, enabled = scale != 1f) { Text("Fit") }
        }
    }
}
