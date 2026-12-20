@file:OptIn(ExperimentalMaterial3Api::class)

package com.universalfileviewer.features.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.universalfileviewer.data.settings.AppSettings
import com.universalfileviewer.engines.structured.CsvDialect
import com.universalfileviewer.engines.structured.CsvTable
import com.universalfileviewer.ui.components.ErrorPanel
import com.universalfileviewer.ui.components.InputDialog
import com.universalfileviewer.ui.components.LoadingBox
import com.universalfileviewer.ui.theme.AppTheme
import com.universalfileviewer.ui.theme.MonoFamily
import com.universalfileviewer.ui.util.formatCount
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.yield

private enum class TableMode { TABLE, RAW }

private class TableSetup(val table: CsvTable, val columns: Int, val guessedHeader: Boolean, val header: List<String>)

private const val RECORD_PAGE = 50
private val CELL_WIDTH = 150.dp
private val NUMBER_WIDTH = 56.dp

@Composable
fun TableViewer(session: PreviewSession, settings: AppSettings, modifier: Modifier = Modifier) {
    var mode by remember { mutableStateOf(TableMode.TABLE) }
    Column(modifier.fillMaxSize()) {
        ModeChips(listOf(TableMode.TABLE to "Table", TableMode.RAW to "Raw"), mode, { mode = it })
        HorizontalDivider()
        if (mode == TableMode.RAW) TextViewer(session, settings, Modifier.weight(1f))
        else TableBody(session, settings, Modifier.weight(1f))
    }
}

@Composable
private fun TableBody(session: PreviewSession, settings: AppSettings, modifier: Modifier) {
    if (session.layout.unit != 1) {
        ErrorPanel("Table view needs an 8-bit encoding", "This file is ${session.layout.charset.name()}. Use the Raw view.", modifier)
        return
    }
    var setup by remember(session) { mutableStateOf<TableSetup?>(null) }
    var error by remember(session) { mutableStateOf<String?>(null) }

    LaunchedEffect(session) {
        try {
            setup = runInterruptible(Dispatchers.IO) {
                val sample = session.reader.readFirstBytes(minOf(64 * 1024L, session.reader.size).toInt())
                val text = String(sample, session.layout.charset)
                val delimiter = if (session.info.detectedFormat.id == "tsv" || session.metadata.extension == "tsv") '\t' else CsvDialect.detect(text)
                val table = CsvTable(session.reader, session.layout, delimiter)
                val header = table.guessHasHeader()
                TableSetup(table, table.columnCount(), header, table.readRecords(0, 1).rows.firstOrNull().orEmpty())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    val s = setup
    when {
        error != null -> ErrorPanel("Could not read the table", error.orEmpty(), modifier)
        s == null -> LoadingBox("Reading table…", modifier)
        else -> TableContent(s, session, settings, modifier)
    }
}

@Composable
private fun TableContent(setup: TableSetup, session: PreviewSession, settings: AppSettings, modifier: Modifier) {
    val table = setup.table
    var hasHeader by remember(setup) { mutableStateOf(setup.guessedHeader) }
    val headerCells = if (hasHeader) setup.header else emptyList()
    val skip = if (hasHeader) 1L else 0L
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()

    var records by remember(table) { mutableLongStateOf(table.recordCount) }
    var done by remember(table) { mutableStateOf(table.isFullyIndexed) }
    var indexError by remember(table) { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<Long?>(null) }
    var goToOpen by remember { mutableStateOf(false) }
    var goToError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(table) {
        try {
            while (true) {
                val finished = runInterruptible(Dispatchers.IO) { table.indexMore(16L * 1024 * 1024) }
                records = table.recordCount
                done = finished
                if (finished) break
                yield()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            indexError = e.message ?: e.javaClass.simpleName
        }
    }

    val cache = remember(table, hasHeader) {
        PagedCache<List<List<String>>> { page ->
            runInterruptible(Dispatchers.IO) { table.readRecords(skip + page * RECORD_PAGE, RECORD_PAGE).rows }
        }
    }
    val rowCount = (records - skip).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    val cols = maxOf(setup.columns, 1)
    val style = TextStyle(fontFamily = MonoFamily, fontSize = settings.textFontSizeSp.sp, color = AppTheme.code.plain)
    val firstVisible by remember { derivedStateOf { listState.firstVisibleItemIndex } }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = hasHeader, onClick = { hasHeader = !hasHeader }, label = { Text("First row is header") })
            Box(Modifier.width(8.dp))
            FilterChip(selected = false, onClick = { goToError = null; goToOpen = true }, label = { Text("Go to row") })
        }
        // Column header, kept in horizontal sync with the rows.
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).horizontalScroll(hScroll)) {
            Cell("#", NUMBER_WIDTH, style.copy(color = AppTheme.code.gutter), bold = true)
            for (c in 0 until cols) {
                Cell(headerCells.getOrNull(c) ?: "Col ${c + 1}", CELL_WIDTH, style, bold = true)
            }
        }
        HorizontalDivider()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                indexError != null -> ErrorPanel("Could not read the table", indexError.orEmpty())
                rowCount == 0 && done -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No data rows", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(count = rowCount) { index ->
                        val page = (index / RECORD_PAGE).toLong()
                        LaunchedEffect(page, hasHeader) { cache.ensure(page) }
                        val row = cache.get(page)?.getOrNull(index % RECORD_PAGE)
                        Row(Modifier.clickable { detail = index.toLong() }.horizontalScroll(hScroll)) {
                            Cell((index + 1).toString(), NUMBER_WIDTH, style.copy(color = AppTheme.code.gutter))
                            for (c in 0 until cols) Cell(row?.getOrNull(c) ?: "", CELL_WIDTH, style)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
            }
            cache.error?.let { err ->
                Text(
                    "Read error: $err", color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.align(Alignment.BottomCenter).background(MaterialTheme.colorScheme.errorContainer).fillMaxWidth().padding(8.dp),
                )
            }
        }
        HorizontalDivider()
        Text(
            "Row ${formatCount(minOf(firstVisible + 1L, maxOf(rowCount.toLong(), 1)))} of ${if (done) "" else "≥ "}${formatCount(rowCount.toLong())} · $cols columns · delimiter ${delimiterName(table.delimiter)}" +
                if (!done) " · indexing…" else "",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }

    detail?.let { idx ->
        val row = cache.get(idx / RECORD_PAGE)?.getOrNull((idx % RECORD_PAGE).toInt()).orEmpty()
        AlertDialog(
            onDismissRequest = { detail = null },
            title = { Text("Row ${idx + 1}") },
            text = {
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(count = maxOf(row.size, 1)) { c ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(headerCells.getOrNull(c) ?: "Col ${c + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(row.getOrNull(c) ?: "", fontFamily = MonoFamily)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("Close") } },
        )
    }

    if (goToOpen) {
        InputDialog(
            title = "Go to row", label = "Row number", numeric = true, error = goToError,
            onDismiss = { goToOpen = false },
            onConfirm = { input ->
                val n = input.trim().toLongOrNull()
                when {
                    n == null || n < 1 -> goToError = "Enter a row number, 1 or higher"
                    n > rowCount -> goToError = "The table has ${if (done) "" else "at least "}${formatCount(rowCount.toLong())} rows"
                    else -> { goToOpen = false; scope.launch { listState.scrollToItem((n - 1).toInt()) } }
                }
            },
        )
    }
}

@Composable
private fun Cell(text: String, width: androidx.compose.ui.unit.Dp, style: TextStyle, bold: Boolean = false) {
    Text(
        text, style = if (bold) style.copy(fontWeight = FontWeight.Bold) else style,
        maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.width(width).padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

private fun delimiterName(d: Char) = when (d) { '\t' -> "TAB"; ',' -> "comma"; ';' -> "semicolon"; '|' -> "pipe"; else -> "'$d'" }
