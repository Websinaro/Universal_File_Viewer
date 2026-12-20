@file:OptIn(ExperimentalMaterial3Api::class)

package com.universalfileviewer.features.preview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import com.universalfileviewer.data.settings.AppSettings
import com.universalfileviewer.engines.structured.YamlOutline
import com.universalfileviewer.engines.text.TextDocument
import com.universalfileviewer.ui.components.ErrorPanel
import com.universalfileviewer.ui.components.LoadingBox
import com.universalfileviewer.ui.theme.AppTheme
import com.universalfileviewer.ui.theme.MonoFamily
import com.universalfileviewer.ui.util.formatCount
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

private enum class YamlMode { OUTLINE, RAW }

private class OutlineResult(val entries: List<YamlOutline.Entry>, val linesRead: Long, val complete: Boolean)

private const val OUTLINE_MAX_LINES = 20_000L

/**
 * YAML is not fully parsed: the engine extracts an outline of keys by indentation, which is
 * honest and safe for untrusted input (no anchors, tags or merge keys are evaluated).
 */
@Composable
fun YamlViewer(session: PreviewSession, settings: AppSettings, modifier: Modifier = Modifier) {
    var mode by remember { mutableStateOf(YamlMode.OUTLINE) }
    var result by remember(session) { mutableStateOf<OutlineResult?>(null) }
    var error by remember(session) { mutableStateOf<String?>(null) }

    LaunchedEffect(session) {
        try {
            result = runInterruptible(Dispatchers.IO) {
                val doc = TextDocument(session.reader, session.layout)
                val lines = ArrayList<String>()
                var next = 0L
                var complete = false
                while (next < OUTLINE_MAX_LINES) {
                    val batch = doc.readLines(next, 1000)
                    if (batch.isEmpty()) { complete = true; break }
                    batch.forEach { lines += it.text }
                    next += batch.size
                    if (batch.size < 1000) { complete = true; break }
                }
                OutlineResult(YamlOutline.extract(lines), next, complete)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    Column(modifier.fillMaxSize()) {
        ModeChips(listOf(YamlMode.OUTLINE to "Outline", YamlMode.RAW to "Raw"), mode, { mode = it })
        HorizontalDivider()
        if (mode == YamlMode.RAW) {
            TextViewer(session, settings, Modifier.weight(1f))
        } else {
            val r = result
            when {
                error != null -> ErrorPanel("Could not read the file", error.orEmpty(), Modifier.weight(1f))
                r == null -> LoadingBox("Reading outline…", Modifier.weight(1f))
                else -> {
                    Text(
                        "Key outline found by indentation. YAML is not fully parsed." +
                            if (!r.complete) " Only the first ${formatCount(r.linesRead)} lines were scanned." else "",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    if (r.entries.isEmpty()) {
                        Text("No mapping keys were found. Use the Raw view.", modifier = Modifier.padding(16.dp))
                    }
                    LazyColumn(Modifier.weight(1f)) {
                        items(count = r.entries.size) { i ->
                            val e = r.entries[i]
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable { session.textJumpLineRequest = e.line.toLong(); mode = YamlMode.RAW }
                                    .padding(start = (16 + e.depth * 16).dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(e.key, fontFamily = MonoFamily, color = AppTheme.code.attribute, modifier = Modifier.weight(1f))
                                Text("line ${e.line + 1}", style = MaterialTheme.typography.labelSmall, color = AppTheme.code.gutter)
                            }
                        }
                    }
                }
            }
        }
    }
}
