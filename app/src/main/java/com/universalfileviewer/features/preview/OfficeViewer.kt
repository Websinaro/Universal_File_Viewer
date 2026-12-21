package com.universalfileviewer.features.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.universalfileviewer.engines.office.OfficeBlock
import com.universalfileviewer.engines.office.OfficeDocument
import com.universalfileviewer.engines.office.OfficeException
import com.universalfileviewer.engines.office.OfficeExtractor
import com.universalfileviewer.engines.office.OfficeKind
import com.universalfileviewer.engines.office.OfficePage
import com.universalfileviewer.ui.components.ErrorPanel
import com.universalfileviewer.ui.components.LoadingBox
import com.universalfileviewer.ui.components.NoticeBanner
import com.universalfileviewer.ui.theme.AppTheme
import com.universalfileviewer.ui.theme.MonoFamily
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** Text and table view of DOCX, XLSX, PPTX and OpenDocument files. It extracts content; it does not reproduce layout. */
@Composable
fun OfficeViewer(session: PreviewSession, modifier: Modifier = Modifier) {
    var doc by remember(session) { mutableStateOf<OfficeDocument?>(null) }
    var error by remember(session) { mutableStateOf<String?>(null) }

    LaunchedEffect(session) {
        try {
            doc = runInterruptible(Dispatchers.IO) { OfficeExtractor.extract(session.reader, session.info.detectedFormat.id) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OfficeException) {
            error = e.message
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    val d = doc
    when {
        error != null -> ErrorPanel("Could not read the document", error.orEmpty() + "\n\nUse the Hex or Inspect tab to look at the raw package.", modifier)
        d == null -> LoadingBox("Reading document…", modifier)
        else -> OfficeContent(d, modifier)
    }
}

@Composable
private fun OfficeContent(doc: OfficeDocument, modifier: Modifier) {
    var pageIndex by remember(doc) { mutableStateOf(0) }
    val page = doc.pages[pageIndex.coerceIn(0, doc.pages.size - 1)]
    val label = when (doc.kind) { OfficeKind.SPREADSHEET -> "Sheet"; OfficeKind.PRESENTATION -> "Slide"; OfficeKind.DOCUMENT -> "Page" }

    Column(modifier.fillMaxSize()) {
        doc.warnings.lastOrNull()?.let { NoticeBanner(it, MaterialTheme.colorScheme.primary) }
        if (doc.pages.size > 1) {
            if (doc.kind == OfficeKind.SPREADSHEET) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((i, p) in doc.pages.withIndex()) FilterChip(selected = i == pageIndex, onClick = { pageIndex = i }, label = { Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    OutlinedButton(onClick = { pageIndex-- }, enabled = pageIndex > 0) { Text("Previous") }
                    Text("$label ${pageIndex + 1} of ${doc.pages.size}", style = MaterialTheme.typography.labelLarge)
                    OutlinedButton(onClick = { pageIndex++ }, enabled = pageIndex < doc.pages.size - 1) { Text("Next") }
                }
            }
        }
        HorizontalDivider()
        if (page.blocks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No text found on this ${label.lowercase()}.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else if (doc.kind == OfficeKind.SPREADSHEET) {
            SheetGrid(page, Modifier.weight(1f))
        } else {
            SelectionContainer(Modifier.weight(1f)) { Blocks(page) }
        }
    }
}

@Composable
private fun Blocks(page: OfficePage) {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
        items(count = page.blocks.size) { i ->
            when (val b = page.blocks[i]) {
                is OfficeBlock.Para -> {
                    val style = when (b.heading) {
                        0 -> MaterialTheme.typography.bodyLarge
                        1 -> MaterialTheme.typography.titleLarge
                        else -> MaterialTheme.typography.titleMedium
                    }
                    Text(b.text.ifEmpty { " " }, style = style, fontWeight = if (b.heading > 0) FontWeight.SemiBold else null)
                }
                is OfficeBlock.Table -> TextTable(b)
            }
        }
    }
}

@Composable
private fun TextTable(t: OfficeBlock.Table) {
    val cols = t.rows.maxOfOrNull { it.size } ?: 0
    Column(Modifier.horizontalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.surfaceVariant)) {
        for (row in t.rows) {
            Row {
                for (c in 0 until cols) {
                    Text(row.getOrNull(c).orEmpty(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(140.dp).padding(8.dp))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

private fun columnName(i: Int): String {
    var n = i + 1
    val sb = StringBuilder()
    while (n > 0) { n--; sb.append('A' + n % 26); n /= 26 }
    return sb.reverse().toString()
}

@Composable
private fun SheetGrid(page: OfficePage, modifier: Modifier) {
    val table = page.blocks.filterIsInstance<OfficeBlock.Table>().firstOrNull()
    if (table == null || table.rows.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Text("This sheet is empty.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    val cols = table.rows.maxOf { it.size }
    val h = rememberScrollState()
    val style = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFamily)
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).horizontalScroll(h)) {
            Text("", Modifier.width(56.dp).padding(8.dp))
            for (c in 0 until cols) Text(columnName(c), style = style.copy(fontWeight = FontWeight.Bold), modifier = Modifier.width(140.dp).padding(8.dp))
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f)) {
            items(count = table.rows.size) { i ->
                Row(Modifier.horizontalScroll(h)) {
                    Text((table.rowNumbers.getOrNull(i) ?: (i + 1)).toString(), style = style.copy(color = AppTheme.code.gutter), modifier = Modifier.width(56.dp).padding(8.dp))
                    val row = table.rows[i]
                    for (c in 0 until cols) Text(row.getOrNull(c).orEmpty(), style = style, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(140.dp).padding(8.dp))
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}
