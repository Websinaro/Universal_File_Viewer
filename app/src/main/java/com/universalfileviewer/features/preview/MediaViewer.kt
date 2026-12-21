package com.universalfileviewer.features.preview

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.ui.components.ErrorPanel
import com.universalfileviewer.ui.components.KeyValueRow
import com.universalfileviewer.ui.components.LoadingBox
import com.universalfileviewer.ui.components.SectionCard
import com.universalfileviewer.ui.util.formatBytes
import com.universalfileviewer.ui.util.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Lets the platform player pull bytes from the read-only reader on demand; the file is never copied. */
private class ReaderMediaDataSource(private val reader: SafeByteReader) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= reader.size) return -1
        val data = reader.readRange(position, minOf(size, 1 shl 20))
        if (data.isEmpty()) return -1
        System.arraycopy(data, 0, buffer, offset, data.size)
        return data.size
    }
    override fun getSize(): Long = reader.size
    override fun close() { /* the reader belongs to the session */ }
}

private class MediaFacts(val rows: List<Pair<String, String>>, val art: Bitmap?, val durationMs: Long)

private const val MAX_ART_BYTES = 8 * 1024 * 1024

private fun readFacts(reader: SafeByteReader, video: Boolean): MediaFacts? {
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(ReaderMediaDataSource(reader))
        fun m(k: Int) = r.extractMetadata(k)?.takeIf { it.isNotBlank() }
        val rows = ArrayList<Pair<String, String>>()
        m(MediaMetadataRetriever.METADATA_KEY_TITLE)?.let { rows += "Title" to it }
        m(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.let { rows += "Artist" to it }
        m(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.let { rows += "Album" to it }
        m(MediaMetadataRetriever.METADATA_KEY_GENRE)?.let { rows += "Genre" to it }
        m(MediaMetadataRetriever.METADATA_KEY_YEAR)?.let { rows += "Year" to it }
        m(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.let { rows += "Container" to it }
        m(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { rows += "Bitrate" to "${it / 1000} kbit/s" }
        if (video) {
            val w = m(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH); val h = m(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            if (w != null && h != null) rows += "Resolution" to "$w × $h"
            m(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.let { if (it != "0") rows += "Rotation" to "$it°" }
            m(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.let { rows += "Frame rate" to it }
            if (m(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes") rows += "Audio track" to "yes"
        }
        val art = r.embeddedPicture?.takeIf { it.size in 1..MAX_ART_BYTES }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        return MediaFacts(rows, art, m(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L)
    } catch (e: RuntimeException) {
        return null
    } finally {
        r.release()
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Audio and video playback with the platform MediaPlayer. Which codecs work depends on the device. */
@Composable
fun MediaViewer(session: PreviewSession, video: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(session) { MediaPlayer() }
    var prepared by remember(session) { mutableStateOf(false) }
    var playing by remember(session) { mutableStateOf(false) }
    var error by remember(session) { mutableStateOf<String?>(null) }
    var durationMs by remember(session) { mutableIntStateOf(0) }
    var positionMs by remember(session) { mutableIntStateOf(0) }
    var dragging by remember(session) { mutableStateOf(false) }
    var dragFraction by remember(session) { mutableFloatStateOf(0f) }
    var videoW by remember(session) { mutableIntStateOf(0) }
    var videoH by remember(session) { mutableIntStateOf(0) }
    var surface by remember(session) { mutableStateOf<SurfaceHolder?>(null) }
    var facts by remember(session) { mutableStateOf<MediaFacts?>(null) }

    DisposableEffect(player) { onDispose { runCatching { player.release() } } }

    // Pause when the app goes to the background.
    DisposableEffect(lifecycle, player) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP && prepared) runCatching { player.pause(); playing = false }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(player) {
        player.setOnPreparedListener { durationMs = it.duration.coerceAtLeast(0); prepared = true }
        player.setOnVideoSizeChangedListener { _, w, h -> videoW = w; videoH = h }
        player.setOnCompletionListener { playing = false; positionMs = durationMs }
        player.setOnErrorListener { _, what, extra ->
            error = "The device could not play this file (error $what/$extra). The codec may not be supported on this phone."
            true
        }
        try {
            withContext(Dispatchers.IO) { player.setDataSource(ReaderMediaDataSource(session.reader)) }
            player.prepareAsync()
        } catch (e: Exception) {
            error = "The device could not open this file: ${e.message ?: e.javaClass.simpleName}"
        }
        facts = withContext(Dispatchers.IO) { readFacts(session.reader, video) }
    }

    LaunchedEffect(surface, prepared) {
        surface?.let { runCatching { player.setDisplay(it) } }
    }

    LaunchedEffect(playing) {
        while (playing) {
            if (!dragging) positionMs = runCatching { player.currentPosition }.getOrDefault(positionMs)
            delay(250)
        }
    }

    // Fullscreen: hide system bars and let PreviewScreen hide its own chrome.
    val fullscreen = session.fullscreen && video
    BackHandler(enabled = fullscreen) { session.fullscreen = false }
    DisposableEffect(fullscreen) {
        val window = context.findActivity()?.window
        if (window != null) {
            val c = WindowCompat.getInsetsController(window, window.decorView)
            if (fullscreen) {
                c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                c.hide(WindowInsetsCompat.Type.systemBars())
            }
            onDispose { c.show(WindowInsetsCompat.Type.systemBars()) }
        } else onDispose { }
    }

    fun togglePlay() {
        if (!prepared) return
        runCatching {
            if (player.isPlaying) { player.pause(); playing = false }
            else {
                if (positionMs >= durationMs - 200 && durationMs > 0) { player.seekTo(0); positionMs = 0 }
                player.start(); playing = true
            }
        }
    }

    if (error != null) { ErrorPanel("Playback failed", error.orEmpty(), modifier); return }

    Column(modifier.fillMaxSize().background(if (video) Color.Black else MaterialTheme.colorScheme.background)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (video) {
                val ratio = if (videoW > 0 && videoH > 0) videoW.toFloat() / videoH else 16f / 9f
                AndroidView(
                    factory = { ctx ->
                        SurfaceView(ctx).apply {
                            this.holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(h: SurfaceHolder) { surface = h }
                                override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {}
                                override fun surfaceDestroyed(h: SurfaceHolder) { runCatching { player.setDisplay(null) }; surface = null }
                            })
                        }
                    },
                    modifier = Modifier.fillMaxWidth().aspectRatio(ratio),
                )
                if (!prepared) LoadingBox("Preparing video…", Modifier)
            } else {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val art = facts?.art
                    if (art != null) {
                        Image(art.asImageBitmap(), contentDescription = "Album art", contentScale = ContentScale.Fit, modifier = Modifier.size(220.dp))
                    }
                    if (!prepared) LoadingBox("Preparing audio…", Modifier.height(80.dp))
                    val rows = facts?.rows.orEmpty()
                    SectionCard("Audio details") {
                        KeyValueRow("Size", formatBytes(session.info.fileSize))
                        KeyValueRow("Format", session.info.detectedFormat.displayName)
                        if (durationMs > 0) KeyValueRow("Duration", formatDuration(durationMs.toLong()))
                        for ((k, v) in rows) KeyValueRow(k, v)
                    }
                }
            }
        }

        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Slider(
                value = if (dragging) dragFraction else if (durationMs > 0) positionMs.toFloat() / durationMs else 0f,
                onValueChange = { dragging = true; dragFraction = it },
                onValueChangeFinished = {
                    val target = (dragFraction * durationMs).toInt()
                    runCatching { player.seekTo(target) }
                    positionMs = target; dragging = false
                },
                enabled = prepared && durationMs > 0,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatDuration((if (dragging) (dragFraction * durationMs).toLong() else positionMs.toLong())) + " / " + formatDuration(durationMs.toLong()),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!video) BackgroundMusicButtons(session.sourceUri) { runCatching { player.pause() }; playing = false }
                    if (video) OutlinedButton(onClick = { session.fullscreen = !session.fullscreen }) { Text(if (fullscreen) "Exit full screen" else "Full screen") }
                    Button(onClick = { togglePlay() }, enabled = prepared) { Text(if (playing) "Pause" else "Play") }
                }
            }
            if (video) {
                val rows = facts?.rows.orEmpty()
                if (rows.isNotEmpty() && !fullscreen) {
                    Text(rows.joinToString(" · ") { it.second }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
            }
        }
    }
}
