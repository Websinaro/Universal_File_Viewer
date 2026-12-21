@file:OptIn(ExperimentalMaterial3Api::class)

package com.universalfileviewer.features.preview

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.universalfileviewer.core.encoding.EncodingDetector
import com.universalfileviewer.engines.archive.ArchiveEntry
import com.universalfileviewer.engines.archive.ArchiveException
import com.universalfileviewer.engines.archive.ArchiveListing
import com.universalfileviewer.engines.archive.ArchiveTree
import com.universalfileviewer.engines.archive.EntryData
import com.universalfileviewer.engines.archive.TarArchive
import com.universalfileviewer.engines.archive.ZipArchive
import com.universalfileviewer.engines.hex.HexRow
import com.universalfileviewer.ui.components.ErrorPanel
import com.universalfileviewer.ui.components.KeyValueRow
import com.universalfileviewer.ui.components.LoadingBox
import com.universalfileviewer.ui.components.NoticeBanner
import com.universalfileviewer.ui.theme.AppTheme
import com.universalfileviewer.ui.theme.MonoFamily
import com.universalfileviewer.ui.util.formatBytes
import com.universalfileviewer.ui.util.formatCount
import java.nio.charset.Charset
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

private const val ENTRY_PREVIEW_BYTES = 256 * 1024
private const val ENTRY_PREVIEW_CHARS = 30_000

/** Folder-style archive browser. Lists entries and previews single entries in memory; nothing is extracted or written. */
@Composable
fun ArchiveViewer(session: PreviewSession, modifier: Modifier = Modifier) {
    val isTar = session.info.detectedFormat.id == "tar"
    var listing by remember(session) { mutableStateOf<ArchiveListing?>(null) }
    var error by remember(session) { mutableStateOf<String?>(null) }
    var prefix by remember(session) { mutableStateOf("") }
    var selected by remember(session) { mutableStateOf<ArchiveEntry?>(null) }

    LaunchedEffect(session) {
        try {
            listing = runInterruptible(Dispatchers.IO) { if (isTar) TarArchive.list(session.reader) else ZipArchive.list(session.reader) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    BackHandler(enabled = prefix.isNotEmpty()) { prefix = prefix.dropLast(1).substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } }

    val l = listing
    when {
        error != null -> ErrorPanel("Could not read the archive", error.orEmpty(), modifier)
        l == null -> LoadingBox("Reading archive index…", modifier)
        l.unsupportedReason != null -> ErrorPanel("Listing not available", l.unsupportedReason.orEmpty(), modifier)
        else -> {
            val nodes = remember(l, prefix) { ArchiveTree.children(l.entries, prefix) }
            Column(modifier.fillMaxSize()) {
                l.problem?.let { NoticeBanner(it, MaterialTheme.colorScheme.error) }
                if (l.truncated) NoticeBanner("Only the first ${formatCount(l.entries.size.toLong())} entries are listed.", AppTheme.code.warning)
                if (l.totalCompressed > 0 && l.totalSize / l.totalCompressed.coerceAtLeast(1) > 100) {
                    NoticeBanner("Very high compression ratio (over 100:1). Previews are size-limited, nothing is extracted.", AppTheme.code.warning)
                }
                Text(
                    "${formatCount(l.entries.size.toLong())} entries · ${formatBytes(l.totalSize)} uncompressed" +
                        (if (l.encryptedCount > 0) " · ${l.encryptedCount} encrypted" else ""),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
                Text(
                    "/" + prefix, fontFamily = MonoFamily, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
                HorizontalDivider()
                LazyColumn(Modifier.weight(1f)) {
                    if (prefix.isNotEmpty()) {
                        item(key = "..") {
                            Text("..  (up)", modifier = Modifier.fillMaxWidth().clickable {
                                prefix = prefix.dropLast(1).substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                            }.padding(16.dp), color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    items(count = nodes.size, key = { (if (nodes[it].isDirectory) "d:" else "f:") + nodes[it].name }) { i ->
                        val n = nodes[i]
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { if (n.isDirectory) prefix = prefix + n.name + "/" else selected = n.entry }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(if (n.isDirectory) "▸" else " ", color = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text(n.name + if (n.isDirectory) "/" else "", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                val sub = if (n.isDirectory) "${n.childCount} item${if (n.childCount == 1) "" else "s"}"
                                else n.entry!!.let { formatBytes(it.size) + " · " + it.method + (if (it.encrypted) " · encrypted" else "") }
                                Text(sub, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
            }
        }
    }

    selected?.let { EntryDialog(session, it, isTar) { selected = null } }
}

@Composable
private fun EntryDialog(session: PreviewSession, entry: ArchiveEntry, isTar: Boolean, onDismiss: () -> Unit) {
    var data by remember(entry) { mutableStateOf<EntryData?>(null) }
    var error by remember(entry) { mutableStateOf<String?>(null) }

    LaunchedEffect(entry) {
        try {
            data = runInterruptible(Dispatchers.IO) {
                if (isTar) TarArchive.readEntry(session.reader, entry, ENTRY_PREVIEW_BYTES) else ZipArchive.readEntry(session.reader, entry, ENTRY_PREVIEW_BYTES)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ArchiveException) {
            error = e.message
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.path.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyValueRow("Path", entry.path)
                KeyValueRow("Size", formatBytes(entry.size))
                if (!isTar) KeyValueRow("Compressed", formatBytes(entry.compressedSize) + " (" + entry.method + ")")
                entry.modified?.let { KeyValueRow("Modified", it) }
                HorizontalDivider()
                val d = data
                when {
                    error != null -> Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    d == null -> Text("Reading…")
                    else -> EntryContent(d)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun EntryContent(d: EntryData) {
    if (d.bytes.isEmpty()) { Text("The entry is empty."); return }
    val enc = EncodingDetector.detect(d.bytes, sampleIsComplete = !d.truncated)
    val style = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFamily)
    if (enc != null) {
        val text = try {
            String(d.bytes, enc.bomLength, d.bytes.size - enc.bomLength, Charset.forName(enc.name))
        } catch (e: Exception) { null }
        if (text != null) {
            Text("Text (${enc.name})" + if (d.truncated || text.length > ENTRY_PREVIEW_CHARS) " · first part only" else "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            SelectionContainer { Text(text.take(ENTRY_PREVIEW_CHARS), style = style) }
            return
        }
    }
    Text("Binary · first ${minOf(d.bytes.size, 512)} bytes", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    val shown = d.bytes.copyOf(minOf(d.bytes.size, 512))
    for (off in shown.indices step 16) {
        val row = HexRow(off.toLong(), shown.copyOfRange(off, minOf(off + 16, shown.size)))
        Text(String.format("%04X  ", off) + row.hexText(16) + "  " + row.asciiText(), style = style.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize))
    }
}
