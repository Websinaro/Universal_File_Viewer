@file:OptIn(ExperimentalMaterial3Api::class)

package com.universalfileviewer.features.preview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.universalfileviewer.engines.fallback.FallbackInspector
import com.universalfileviewer.engines.fallback.FallbackReport
import com.universalfileviewer.ui.components.ErrorPanel
import com.universalfileviewer.ui.components.KeyValueRow
import com.universalfileviewer.ui.components.LoadingBox
import com.universalfileviewer.ui.components.SectionCard
import com.universalfileviewer.ui.theme.AppTheme
import com.universalfileviewer.ui.theme.MonoFamily
import com.universalfileviewer.ui.util.formatBytes
import com.universalfileviewer.ui.util.formatHexOffset
import com.universalfileviewer.ui.util.formatPercent
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** Generic inspection for any file: entropy, byte statistics, header bytes and embedded strings. */
@Composable
fun InspectorViewer(session: PreviewSession, modifier: Modifier = Modifier) {
    var report by remember(session) { mutableStateOf<FallbackReport?>(null) }
    var error by remember(session) { mutableStateOf<String?>(null) }

    LaunchedEffect(session) {
        try {
            report = runInterruptible(Dispatchers.IO) {
                FallbackInspector.inspect(session.reader, minOf(FallbackInspector.DEFAULT_SAMPLE_BYTES, session.reader.limits.maxSingleReadBytes))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    val r = report
    when {
        error != null -> ErrorPanel("Could not inspect the file", error.orEmpty(), modifier)
        r == null -> LoadingBox("Analysing bytes…", modifier)
        else -> LazyColumn(modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                SectionCard("Verdict") {
                    Text(r.verdict, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Based on the first ${formatBytes(r.sampledBytes.toLong())} of ${formatBytes(r.fileSize)}.",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                SectionCard("Byte statistics") {
                    Text("Entropy ${String.format(Locale.US, "%.2f", r.entropy)} of 8 bits per byte", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(progress = { (r.entropy / 8.0).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    KeyValueRow("Printable", formatPercent(r.printableRatio))
                    KeyValueRow("Zero bytes", formatPercent(r.nulRatio))
                    if (r.topBytes.isNotEmpty()) {
                        KeyValueRow(
                            "Most common",
                            r.topBytes.joinToString("\n") { String.format(Locale.US, "0x%02X  ×%,d", it.value, it.count) },
                            mono = true,
                        )
                    }
                }
            }
            if (r.headHex.isNotEmpty()) {
                item {
                    SectionCard("First bytes") {
                        Text(r.headHex, fontFamily = MonoFamily, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.clickable { session.showHexAt(0) })
                        Text("Tap to open the hex view", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                Text(
                    if (r.strings.isEmpty()) "No readable strings found" else "Strings (${r.strings.size}) — tap to jump to the offset",
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                )
            }
            items(count = r.strings.size) { i ->
                val s = r.strings[i]
                Row(
                    Modifier.fillMaxWidth().clickable { session.showHexAt(s.offset) }.padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(formatHexOffset(s.offset, 6), fontFamily = MonoFamily, style = MaterialTheme.typography.labelMedium, color = AppTheme.code.gutter)
                    Text(s.text, fontFamily = MonoFamily, style = MaterialTheme.typography.bodyMedium, maxLines = 2, modifier = Modifier.weight(1f))
                    if (s.utf16) Text("UTF-16", style = MaterialTheme.typography.labelSmall, color = AppTheme.code.gutter)
                }
            }
        }
    }
}
