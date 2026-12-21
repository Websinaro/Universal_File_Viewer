package com.universalfileviewer.features.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.universalfileviewer.core.signatures.FormatRegistry
import com.universalfileviewer.data.recent.RecentFile
import com.universalfileviewer.ui.components.KeyValueRow
import com.universalfileviewer.ui.components.SectionCard
import com.universalfileviewer.ui.util.formatBytes
import com.universalfileviewer.ui.util.formatRelativeTime

@Composable
fun HomeScreen(
    recents: List<RecentFile>,
    onOpenPicker: () -> Unit,
    onOpenRecent: (RecentFile) -> Unit,
    onShowAllRecents: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Universal File Viewer", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Inspect any file. Read-only, offline, nothing leaves your device.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Surface(
            shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Open a file", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(
                    "The format is detected from the file's actual bytes, not its name, so a mislabelled file still opens correctly.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Button(onClick = onOpenPicker) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Choose file")
                }
            }
        }

        if (recents.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onShowAllRecents) { Text("See all") }
                }
                for (f in recents.take(3)) RecentRow(f, onClick = { onOpenRecent(f) })
            }
        }

        SectionCard("Viewers available now") {
            KeyValueRow("Text & code", "Syntax highlighting, line numbers, search, go to line, any size")
            KeyValueRow("JSON", "Collapsible tree, formatted view, key and value search")
            KeyValueRow("XML", "Collapsible tree and formatted view")
            KeyValueRow("CSV / TSV", "Paged table, delimiter detection, row inspector")
            KeyValueRow("YAML", "Key outline (not a full parse)")
            KeyValueRow("Images", "PNG, JPEG, GIF, WebP, BMP and more your device can decode: zoom, pan, transparency")
            KeyValueRow("Archives", "ZIP, JAR, APK and TAR: browse folders, preview entries safely")
            KeyValueRow("Executables", "PE/EXE/DLL, ELF/SO, DEX, Java class, WASM: headers and sections (never run)")
            KeyValueRow("Audio & video", "Playback, seek, metadata, album art, full screen (codecs depend on your phone)")
            KeyValueRow("PDF", "Page rendering, zoom, go to page (no text search or password support)")
            KeyValueRow("Office", "DOCX, XLSX, PPTX, ODT, ODS, ODP: text, tables, sheets and slide text (no layout)")
            KeyValueRow("Any file", "Hex view with search and jump, plus a byte and strings inspector")
        }

        SectionCard("Identified, shown via hex and info") {
            Text(
                "Legacy DOC/XLS/PPT, RTF, RAR/7z/gzip archives and 3D models are detected from their bytes. " +
                    "Dedicated viewers for them are not built yet, so for now they open in the hex view with full format details.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "${FormatRegistry.all.size} formats in the detection registry.",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun RecentRow(file: RecentFile, onClick: () -> Unit, trailing: @Composable (() -> Unit)? = null) {
    Surface(
        shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(PaddingValues(start = 16.dp, top = 10.dp, bottom = 10.dp, end = if (trailing == null) 16.dp else 4.dp)), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(file.formatName.takeIf { it.isNotEmpty() }, formatBytes(file.sizeBytes), formatRelativeTime(System.currentTimeMillis(), file.openedAtMillis).takeIf { it.isNotEmpty() })
                        .filterNotNull().joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            trailing?.invoke()
        }
    }
}
