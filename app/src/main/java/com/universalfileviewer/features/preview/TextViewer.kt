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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import com.universalfileviewer.core.search.SearchResult
import com.universalfileviewer.data.settings.AppSettings
import com.universalfileviewer.engines.text.Highlighters
import com.universalfileviewer.engines.text.LineHighlighter
import com.universalfileviewer.engines.text.TextDocument
import com.universalfileviewer.engines.text.TextLine
import com.universalfileviewer.engines.text.TokenSpan
import com.universalfileviewer.engines.text.TokenType
import com.universalfileviewer.ui.components.ErrorPanel
import com.universalfileviewer.ui.components.InputDialog
import com.universalfileviewer.ui.components.LoadingBox
import com.universalfileviewer.ui.theme.AppTheme
import com.universalfileviewer.ui.theme.CodeColors
import com.universalfileviewer.ui.theme.MonoFamily
import com.universalfileviewer.ui.util.formatBytes
import com.universalfileviewer.ui.util.formatCount
import com.universalfileviewer.ui.util.parseLineColumn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.yield

private const val PAGE_LINES = 64
private const val WARM_UP_LINES = 200

private class TextPage(val lines: List<TextLine>, val spans: List<List<TokenSpan>>)

private class Match(val line: Long, val column: Int, val length: Int, val offset: Long)

/**
 * Windowed, read-only text viewer: syntax highlighting, line numbers, word wrap, search and
 * go-to line:column. Only the lines near the viewport are ever read, so size does not matter.
 */
@Composable
fun TextViewer(session: PreviewSession, settings: AppSettings, modifier: Modifier = Modifier) {
    val doc = remember(session) {
        try { TextDocument(session.reader, session.layout) } catch (e: Exception) { null }
    }
    if (doc == null) {
        ErrorPanel("Text view unavailable", "The size of this file is unknown, so it cannot be paged as text.", modifier)
        return
    }
    val highlighter: LineHighlighter? = remember(session) { Highlighters.forFormat(session.info.detectedFormat.id) }
    val colors = AppTheme.code
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var lineCount by remember(doc) { mutableLongStateOf(doc.lineCount) }
    var fullyIndexed by remember(doc) { mutableStateOf(doc.isFullyIndexed) }
    var indexError by remember(doc) { mutableStateOf<String?>(null) }

    // Background line indexing; the list grows as lines are discovered.
    LaunchedEffect(doc) {
        try {
            while (true) {
                val done = runInterruptible(Dispatchers.IO) { doc.indexMore(16L * 1024 * 1024) }
                lineCount = doc.lineCount
                fullyIndexed = done
                if (done) break
                yield()
            }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            indexError = e.message ?: e.javaClass.simpleName
        }
    }

    val cache = remember(doc, highlighter) {
        PagedCache<TextPage> { page ->
            runInterruptible(Dispatchers.IO) {
                val first = page * PAGE_LINES
                val warmStart = maxOf(0L, first - WARM_UP_LINES)
                val warm = if (highlighter != null && first > 0) doc.readLines(warmStart, (first - warmStart).toInt()).map { it.text } else emptyList()
                val lines = doc.readLines(first, PAGE_LINES)
                val spans = if (highlighter != null) {
                    Highlighters.highlightWindow(highlighter, lines.map { it.text }, warm)
                } else lines.map { emptyList() }
                TextPage(lines, spans)
            }
        }
    }

    var wrap by remember(settings.wordWrap) { mutableStateOf(settings.wordWrap) }
    var showNumbers by remember(settings.showLineNumbers) { mutableStateOf(settings.showLineNumbers) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var ignoreCase by remember { mutableStateOf(true) }
    var match by remember { mutableStateOf<Match?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var resumeOffset by remember { mutableStateOf<Long?>(null) }
    var goToOpen by remember { mutableStateOf(false) }
    var goToError by remember { mutableStateOf<String?>(null) }
    val hScroll = rememberScrollState()

    suspend fun scrollToLine(line: Long) {
        // Make sure the line exists (this indexes further if needed), then scroll to it.
        val start = runInterruptible(Dispatchers.IO) { doc.lineStartOffset(line) }
        lineCount = maxOf(lineCount, doc.lineCount)
        if (start != null) listState.scrollToItem(minOf(line, Int.MAX_VALUE.toLong()).toInt())
        else status = "Line ${formatCount(line + 1)} does not exist"
    }

    fun search(forward: Boolean, from: Long?) {
        if (query.isEmpty()) return
        scope.launch {
            status = "Searching…"
            val origin = from ?: match?.let { if (forward) it.offset + session.layout.unit else maxOf(0L, it.offset - session.layout.unit) }
                ?: if (forward) 0L else maxOf(0L, doc.sizeBytes - 1)
            try {
                val r = runInterruptible(Dispatchers.IO) { doc.find(query, origin, forward, ignoreCase) }
                when (r) {
                    is SearchResult.Found -> {
                        val lc = runInterruptible(Dispatchers.IO) { doc.offsetToLineColumn(r.offset) }
                        match = Match(lc.line, lc.column, query.length, r.offset)
                        resumeOffset = null
                        status = "Line ${formatCount(lc.line + 1)}, column ${lc.column + 1}"
                        scrollToLine(lc.line)
                    }
                    SearchResult.NotFound -> { resumeOffset = null; match = null; status = "No more matches. Search again to wrap around." }
                    is SearchResult.LimitReached -> { resumeOffset = r.resumeOffset; status = "Scanned a large part without a match. Search again to continue." }
                }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "Search failed: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    // Jump requests from other tabs (YAML outline, etc.).
    val jump = session.textJumpLineRequest
    LaunchedEffect(jump) {
        if (jump != null) { scrollToLine(jump); session.textJumpLineRequest = null }
    }

    val gutterDigits = remember(lineCount) { maxOf(3, lineCount.toString().length) }
    val fontSize = settings.textFontSizeSp.sp
    val monoStyle = TextStyle(fontFamily = MonoFamily, fontSize = fontSize, lineHeight = (settings.textFontSizeSp * 1.45f).sp, color = colors.plain)
    val currentLine by remember { derivedStateOf { listState.firstVisibleItemIndex.toLong() + 1 } }

    Column(modifier.fillMaxSize()) {
        // Toolbar
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = { searchOpen = !searchOpen }) { Icon(Icons.Filled.Search, contentDescription = "Search") }
            FilterChip(selected = false, onClick = { goToError = null; goToOpen = true }, label = { Text("Go to") })
            FilterChip(selected = wrap, onClick = { wrap = !wrap }, label = { Text("Wrap") })
            FilterChip(selected = showNumbers, onClick = { showNumbers = !showNumbers }, label = { Text("Lines") })
        }
        if (searchOpen) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it; match = null },
                    singleLine = true, modifier = Modifier.weight(1f),
                    placeholder = { Text("Find in file") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search(true, resumeOffset) }),
                )
                IconButton(onClick = { search(false, null) }) { Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Previous match") }
                IconButton(onClick = { search(true, resumeOffset) }) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Next match") }
                IconButton(onClick = { searchOpen = false; match = null; status = null }) { Icon(Icons.Filled.Close, contentDescription = "Close search") }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = ignoreCase, onClick = { ignoreCase = !ignoreCase }, label = { Text("Ignore case (ASCII)") })
                if (status != null) Text(status!!, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider()

        Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
            when {
                indexError != null -> ErrorPanel("Could not read the file", indexError!!)
                lineCount == 0L && fullyIndexed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("The file is empty", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                lineCount == 0L -> LoadingBox("Indexing lines…")
                else -> SelectionContainer {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        items(count = minOf(lineCount, Int.MAX_VALUE.toLong()).toInt()) { index ->
                            val page = (index / PAGE_LINES).toLong()
                            LaunchedEffect(page) { cache.ensure(page) }
                            val data = cache.get(page)
                            val line = data?.lines?.getOrNull(index % PAGE_LINES)
                            val spans = data?.spans?.getOrNull(index % PAGE_LINES).orEmpty()
                            val m = match?.takeIf { it.line == index.toLong() }
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.Top) {
                                if (showNumbers) {
                                    Text(
                                        (index + 1).toString().padStart(gutterDigits),
                                        style = monoStyle.copy(color = colors.gutter), textAlign = TextAlign.End,
                                        modifier = Modifier.padding(end = 10.dp),
                                    )
                                }
                                val text = if (line == null) AnnotatedString(" ") else highlightedLine(line, spans, colors, m)
                                if (wrap) {
                                    Text(text, style = monoStyle, modifier = Modifier.weight(1f))
                                } else {
                                    Box(Modifier.weight(1f).horizontalScroll(hScroll)) {
                                        Text(text, style = monoStyle, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            cache.error?.let { err ->
                Text(
                    "Read error: $err", color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.align(Alignment.BottomCenter).background(MaterialTheme.colorScheme.errorContainer).fillMaxWidth().padding(8.dp),
                )
            }
        }
        HorizontalDivider()
        val enc = session.info.encoding?.name ?: "UTF-8 (assumed)"
        val countText = (if (fullyIndexed) "" else "≥ ") + formatCount(lineCount) + " lines"
        Text(
            "Ln ${formatCount(minOf(currentLine, maxOf(lineCount, 1)))} · $countText · $enc · ${formatBytes(doc.sizeBytes)}" + if (!fullyIndexed) " · indexing…" else "",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }

    if (goToOpen) {
        InputDialog(
            title = "Go to line", label = "Line or line:column", hint = "Example: 120 or 120:8", error = goToError,
            onDismiss = { goToOpen = false },
            onConfirm = { input ->
                val lc = parseLineColumn(input)
                if (lc == null) goToError = "Enter a line number, optionally followed by :column"
                else {
                    goToOpen = false
                    scope.launch {
                        scrollToLine(lc.first)
                        // Mark the target column so the position is visible.
                        val off = runInterruptible(Dispatchers.IO) { doc.lineColumnToOffset(lc.first, lc.second) }
                        if (off != null) match = Match(lc.first, lc.second, 1, off)
                    }
                }
            },
        )
    }
}

private fun colorFor(type: TokenType, c: CodeColors): Color = when (type) {
    TokenType.KEYWORD -> c.keyword
    TokenType.STRING -> c.string
    TokenType.COMMENT -> c.comment
    TokenType.NUMBER -> c.number
    TokenType.TAG -> c.tag
    TokenType.ATTRIBUTE -> c.attribute
    TokenType.INSERTED -> c.inserted
    TokenType.DELETED -> c.deleted
    TokenType.HUNK -> c.hunk
    TokenType.META -> c.meta
}

private fun highlightedLine(line: TextLine, spans: List<TokenSpan>, colors: CodeColors, match: Match?): AnnotatedString {
    val text = if (line.text.isEmpty()) " " else line.text
    return buildAnnotatedString {
        append(text)
        for (s in spans) {
            val start = s.start.coerceIn(0, text.length)
            val end = s.end.coerceIn(start, text.length)
            if (end > start) addStyle(SpanStyle(color = colorFor(s.type, colors)), start, end)
        }
        if (line.truncated) append("  … (line cut for display)")
        if (match != null) {
            val s = match.column.coerceIn(0, text.length)
            val e = (match.column + match.length).coerceIn(s, text.length)
            if (e > s) addStyle(SpanStyle(background = colors.currentMatchBackground), s, e)
        }
    }
}
