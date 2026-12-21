package com.universalfileviewer.features.preview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import com.universalfileviewer.engines.executable.ExecutableInspector
import com.universalfileviewer.engines.executable.ExecutableReport
import com.universalfileviewer.ui.components.ErrorPanel
import com.universalfileviewer.ui.components.KeyValueRow
import com.universalfileviewer.ui.components.LoadingBox
import com.universalfileviewer.ui.components.SectionCard
import com.universalfileviewer.ui.theme.AppTheme
import com.universalfileviewer.ui.theme.MonoFamily
import com.universalfileviewer.ui.util.formatBytes
import com.universalfileviewer.ui.util.formatHexOffset
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** Header and section inspector for PE, ELF, DEX, Java class and WebAssembly files. Reads headers only; never runs the file. */
@Composable
fun ExecutableViewer(session: PreviewSession, modifier: Modifier = Modifier) {
    var report by remember(session) { mutableStateOf<ExecutableReport?>(null) }
    var error by remember(session) { mutableStateOf<String?>(null) }

    LaunchedEffect(session) {
        try {
            report = runInterruptible(Dispatchers.IO) { ExecutableInspector.inspect(session.reader, session.info.detectedFormat.id) }
            if (report == null) error = "No header parser for this format."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    val r = report
    when {
        error != null -> ErrorPanel("Could not inspect the file", error.orEmpty(), modifier)
        r == null -> LoadingBox("Reading headers…", modifier)
        else -> LazyColumn(
            modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionCard("${r.kind} header") {
                    for ((k, v) in r.fields) KeyValueRow(k, v, mono = true)
                    if (r.fields.isEmpty()) Text("No header fields could be read.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Inspection only: the file is never executed, loaded or installed.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (r.warnings.isNotEmpty()) {
                item {
                    SectionCard("Warnings") {
                        for (w in r.warnings) Text("• $w", color = AppTheme.code.warning, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (r.sections.isNotEmpty()) {
                item {
                    Text("Sections (${r.sections.size}) — tap to open in hex", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                items(count = r.sections.size) { i ->
                    val s = r.sections[i]
                    Row(
                        Modifier.fillMaxWidth().clickable { session.showHexAt(s.fileOffset) }.padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                            Text(s.name, fontFamily = MonoFamily, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "file ${formatHexOffset(s.fileOffset, 6)} · ${formatBytes(s.size)}" +
                                    (if (s.virtualAddress != 0L) " · addr ${formatHexOffset(s.virtualAddress, 6)}" else "") +
                                    (if (s.flags.isNotEmpty()) " · ${s.flags}" else ""),
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
