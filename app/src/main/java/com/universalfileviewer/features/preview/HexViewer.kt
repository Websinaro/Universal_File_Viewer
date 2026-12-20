@file:OptIn(ExperimentalMaterial3Api::class)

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.universalfileviewer.core.search.SearchResult
import com.universalfileviewer.data.settings.AppSettings
import com.universalfileviewer.engines.hex.HexRow
import com.universalfileviewer.engines.hex.HexViewerEngine
import com.universalfileviewer.ui.components.ErrorPanel
import com.universalfileviewer.ui.components.InputDialog
import com.universalfileviewer.ui.theme.AppTheme
import com.universalfileviewer.ui.theme.MonoFamily
import com.universalfileviewer.ui.util.formatBytes
import com.universalfileviewer.ui.util.formatHexOffset
import com.universalfileviewer.ui.util.parseOffset
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

private const val HEX_PAGE_ROWS = 64

private class HexMatch(val offset: Long, val length: Int)

/**
 * Hex inspector for any file: offsets, hex, ASCII, bytes-per-row, jump to offset, hex/ASCII search
 * and a position slider for very large files. Only visible rows are read.
 */
@Composable
fun HexViewer(session: PreviewSession, settings: AppSettings, modifier: Modifier = Modifier) {
    var bytesPerRow by remember(settings.hexBytesPerRow) { mutableStateOf(settings.hexBytesPerRow) }
    val engine = remember(session, bytesPerRow) {
        try { HexViewerEngine(session.reader, bytesPerRow) } catch (e: Exception) { null }
    }
    val size = remember(engine) { try { engine?.size } catch (e: Exception) { null } }
    if (engine == null || size == null) {
        ErrorPanel("Hex view unavailable", "The size of this file is unknown, so it cannot be paged.", modifier)
        return
    }

    val colors = AppTheme.code
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val rowCount = minOf(engine.rowCount, Int.MAX_VALUE.toLong()).toInt()
    val hScroll = rememberScrollState()

    val cache = remember(engine) {
        PagedCache<List<HexRow>> { page ->
            runInterruptible(Dispatchers.IO) { engine.readRows(page * HEX_PAGE_ROWS, HEX_PAGE_ROWS) }
        }
    }

    var searchOpen by remember { mutableStateOf(false) }
    var asciiMode by remember { mutableStateOf(false) }
    var ignoreCase by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var queryError by remember { mutableStateOf<String?>(null) }
    var match by remember { mutableStateOf<HexMatch?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var resume by remember { mutableStateOf<Long?>(null) }
    var jumpOpen by remember { mutableStateOf(false) }
    var jumpError by remember { mutableStateOf<String?>(null) }

    suspend fun goTo(offset: Long, length: Int = 1) {
        val row = engine.rowOf(offset)
        match = HexMatch(offset, length)
        listState.scrollToItem(minOf(row, Int.MAX_VALUE.toLong()).toInt())
    }

    // Jump requests from the inspector (string offsets).
    val request = session.hexJumpRequest
    LaunchedEffect(request, engine) {
        if (request != null) {
            if (request in 0 until maxOf(size, 1L)) goTo(request, 1)
            session.hexJumpRequest = null
        }
    }

    fun search(forward: Boolean) {
        queryError = null
        scope.launch {
            val pattern: ByteArray? = if (asciiMode) {
                if (query.isEmpty()) null else if (query.any { it.code > 255 }) { queryError = "Only ASCII/Latin-1 characters can be searched"; null } else query.toByteArray(Charsets.ISO_8859_1)
            } else {
                HexViewerEngine.parseHexPattern(query).also { if (it == null) queryError = "Enter an even number of hex digits, e.g. DE AD BE EF" }
            }
            if (pattern == null) return@launch
            status = "Searching…"
            val from = resume ?: match?.let { if (forward) it.offset + 1 else it.offset - 1 } ?: if (forward) 0L else size - 1
            if (from < 0) { status = "No more matches"; match = null; return@launch }
            try {
                val r = if (asciiMode && ignoreCase) {
                    runInterruptible(Dispatchers.IO) { engine.findAscii(query, from, forward, ignoreCase = true) }
                } else {
                    engine.findBytesAsync(pattern, from, forward)
                }
                when (r) {
                    is SearchResult.Found -> { resume = null; status = "Match at ${formatHexOffset(r.offset)}"; goTo(r.offset, r.length) }
                    SearchResult.NotFound -> { resume = null; match = null; status = "No more matches. Search again to wrap around." }
                    is SearchResult.LimitReached -> { resume = r.resumeOffset; status = "Scanned a large part without a match. Search again to continue." }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "Search failed: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    val monoStyle = TextStyle(fontFamily = MonoFamily, fontSize = settings.textFontSizeSp.sp.times(0.92f), color = colors.plain)
    val firstRow by remember { derivedStateOf { listState.firstVisibleItemIndex.toLong() } }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = { searchOpen = !searchOpen }) { Icon(Icons.Filled.Search, contentDescription = "Search") }
            FilterChip(selected = false, onClick = { jumpError = null; jumpOpen = true }, label = { Text("Go to offset") })
            for (n in AppSettings.HEX_ROW_CHOICES) {
                FilterChip(selected = bytesPerRow == n, onClick = { bytesPerRow = n; match = null }, label = { Text("$n") })
            }
        }
        if (searchOpen) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it; queryError = null; resume = null },
                    singleLine = true, modifier = Modifier.weight(1f),
                    placeholder = { Text(if (asciiMode) "ASCII text" else "Hex bytes, e.g. 50 4B 03 04") },
                    isError = queryError != null,
                    supportingText = if (queryError != null) { { Text(queryError.orEmpty()) } } else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search(true) }),
                )
                IconButton(onClick = { search(false) }) { Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Previous match") }
                IconButton(onClick = { search(true) }) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Next match") }
                IconButton(onClick = { searchOpen = false; match = null; status = null }) { Icon(Icons.Filled.Close, contentDescription = "Close search") }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = !asciiMode, onClick = { asciiMode = false; resume = null }, label = { Text("Hex") })
                FilterChip(selected = asciiMode, onClick = { asciiMode = true; resume = null }, label = { Text("ASCII") })
                if (asciiMode) FilterChip(selected = ignoreCase, onClick = { ignoreCase = !ignoreCase }, label = { Text("Aa") })
                if (status != null) Text(status!!, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider()

        Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
            if (size == 0L) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("The file is empty", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(count = rowCount) { index ->
                        val page = (index / HEX_PAGE_ROWS).toLong()
                        LaunchedEffect(page, engine) { cache.ensure(page) }
                        val row = cache.get(page)?.getOrNull(index % HEX_PAGE_ROWS)
                        Row(Modifier.horizontalScroll(hScroll).padding(horizontal = 8.dp)) {
                            Text(
                                if (row != null) engine.formatOffset(row.offset) else engine.formatOffset(index.toLong() * bytesPerRow),
                                style = monoStyle.copy(color = colors.gutter),
                            )
                            Text("  ", style = monoStyle)
                            Text(hexText(row, bytesPerRow, match, colors.currentMatchBackground), style = monoStyle)
                            Text("  ", style = monoStyle)
                            Text(asciiText(row, match, colors.currentMatchBackground), style = monoStyle.copy(color = colors.string))
                        }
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
        if (rowCount > 1) {
            Slider(
                value = (firstRow.toFloat() / (rowCount - 1).coerceAtLeast(1)).coerceIn(0f, 1f),
                onValueChange = { f -> scope.launch { listState.scrollToItem((f * (rowCount - 1)).toInt()) } },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        HorizontalDivider()
        Text(
            "${formatHexOffset(firstRow * bytesPerRow, engine.offsetWidth)} of ${formatHexOffset(size, engine.offsetWidth)} · ${formatBytes(size)} · $bytesPerRow bytes/row",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }

    if (jumpOpen) {
        InputDialog(
            title = "Go to offset", label = "Offset", hint = "Hex with 0x prefix (0x1F40) or decimal (8000)", error = jumpError,
            onDismiss = { jumpOpen = false },
            onConfirm = { input ->
                val off = parseOffset(input)
                when {
                    off == null -> jumpError = "Not a valid offset"
                    off >= size -> jumpError = "Beyond the end of the file (size ${formatHexOffset(size)})"
                    else -> { jumpOpen = false; scope.launch { goTo(off, 1) } }
                }
            },
        )
    }
}

private fun hexText(row: HexRow?, bytesPerRow: Int, match: HexMatch?, highlight: androidx.compose.ui.graphics.Color): AnnotatedString {
    if (row == null) return AnnotatedString(" ".repeat(bytesPerRow * 3 - 1))
    val text = row.hexText(bytesPerRow)
    return buildAnnotatedString {
        append(text)
        if (match != null) {
            val a = (match.offset - row.offset).coerceIn(0, row.bytes.size.toLong()).toInt()
            val b = (match.offset + match.length - row.offset).coerceIn(0, row.bytes.size.toLong()).toInt()
            if (b > a) addStyle(SpanStyle(background = highlight), a * 3, b * 3 - 1)
        }
    }
}

private fun asciiText(row: HexRow?, match: HexMatch?, highlight: androidx.compose.ui.graphics.Color): AnnotatedString {
    if (row == null) return AnnotatedString(" ")
    val text = row.asciiText()
    return buildAnnotatedString {
        append(text)
        if (match != null) {
            val a = (match.offset - row.offset).coerceIn(0, row.bytes.size.toLong()).toInt()
            val b = (match.offset + match.length - row.offset).coerceIn(0, row.bytes.size.toLong()).toInt()
            if (b > a) addStyle(SpanStyle(background = highlight), a, b)
        }
    }
}
