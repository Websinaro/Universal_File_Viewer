@file:OptIn(ExperimentalMaterial3Api::class)

package com.universalfileviewer.features.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.universalfileviewer.engines.text.LineHighlighter
import com.universalfileviewer.engines.text.TokenType
import com.universalfileviewer.ui.components.ErrorPanel
import com.universalfileviewer.ui.theme.AppTheme
import com.universalfileviewer.ui.theme.CodeColors
import com.universalfileviewer.ui.theme.MonoFamily

/** Colour roles for tree rows, resolved to real colours at composition time. */
enum class Tone { PLAIN, KEY, STRING, NUMBER, KEYWORD, TAG, ATTRIBUTE, COMMENT, MUTED }

enum class RowKind { LEAF, BRANCH_COLLAPSED, BRANCH_EXPANDED, MORE }

/** One visible line of a tree view (JSON or XML), already flattened. */
class TreeRow(
    val id: String,
    val depth: Int,
    val kind: RowKind,
    val title: String?,
    val titleTone: Tone,
    val value: String,
    val valueTone: Tone,
)

private fun toneColor(t: Tone, c: CodeColors, fallback: Color): Color = when (t) {
    Tone.PLAIN -> c.plain
    Tone.KEY -> c.attribute
    Tone.STRING -> c.string
    Tone.NUMBER -> c.number
    Tone.KEYWORD -> c.keyword
    Tone.TAG -> c.tag
    Tone.ATTRIBUTE -> c.attribute
    Tone.COMMENT -> c.comment
    Tone.MUTED -> fallback
}

/** Collapsible tree list. Branch rows toggle on tap; MORE rows reveal more children. */
@Composable
fun TreeList(
    rows: List<TreeRow>,
    fontSizeSp: Int,
    listState: LazyListState,
    onToggle: (String) -> Unit,
    onMore: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.code
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val style = TextStyle(fontFamily = MonoFamily, fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.5f).sp, color = colors.plain)
    val hScroll = rememberScrollState()
    LazyColumn(state = listState, modifier = modifier.fillMaxSize()) {
        items(count = rows.size, key = { rows[it].id }) { i ->
            val r = rows[i]
            val clickable = r.kind != RowKind.LEAF
            Row(
                Modifier.fillMaxWidth()
                    .let { if (clickable) it.clickable { if (r.kind == RowKind.MORE) onMore(r.id) else onToggle(r.id) } else it }
                    .padding(start = (8 + r.depth * 14).dp, end = 8.dp, top = 2.dp, bottom = 2.dp)
                    .horizontalScroll(hScroll),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val caret = when (r.kind) {
                    RowKind.BRANCH_COLLAPSED -> "▸"
                    RowKind.BRANCH_EXPANDED -> "▾"
                    RowKind.MORE -> "＋"
                    RowKind.LEAF -> " "
                }
                Text(caret, style = style.copy(color = muted))
                if (r.title != null) Text(r.title, style = style.copy(color = toneColor(r.titleTone, colors, muted)), softWrap = false)
                Text(r.value, style = style.copy(color = toneColor(r.valueTone, colors, muted)), softWrap = false)
            }
        }
    }
}

/** Pretty-printed text (from JsonFormatter/XmlFormatter) shown as a read-only, line-numbered list. */
@Composable
fun FormattedTextList(
    text: String,
    truncated: Boolean,
    highlighter: LineHighlighter?,
    fontSizeSp: Int,
    modifier: Modifier = Modifier,
) {
    val lines = androidx.compose.runtime.remember(text) { text.split('\n') }
    val colors = AppTheme.code
    val style = TextStyle(fontFamily = MonoFamily, fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.45f).sp, color = colors.plain)
    val hScroll = rememberScrollState()
    val digits = maxOf(3, lines.size.toString().length)
    androidx.compose.foundation.layout.Column(modifier.fillMaxSize()) {
        if (truncated) {
            Text(
                "Output was cut at 2,000,000 characters. Use the Raw view for the rest.",
                style = MaterialTheme.typography.labelMedium, color = colors.warning,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
            items(count = lines.size) { i ->
                Row(Modifier.padding(horizontal = 8.dp)) {
                    Text((i + 1).toString().padStart(digits), style = style.copy(color = colors.gutter), modifier = Modifier.padding(end = 10.dp))
                    Box(Modifier.weight(1f).horizontalScroll(hScroll)) {
                        Text(highlightPlain(lines[i], highlighter, colors), style = style, softWrap = false)
                    }
                }
            }
        }
    }
}

private fun highlightPlain(line: String, h: LineHighlighter?, c: CodeColors): AnnotatedString {
    val text = if (line.isEmpty()) " " else line
    if (h == null) return AnnotatedString(text)
    val spans = h.highlightLine(text).spans
    return buildAnnotatedString {
        append(text)
        for (s in spans) {
            val a = s.start.coerceIn(0, text.length)
            val b = s.end.coerceIn(a, text.length)
            if (b > a) addStyle(SpanStyle(color = when (s.type) {
                TokenType.KEYWORD -> c.keyword; TokenType.STRING -> c.string; TokenType.COMMENT -> c.comment
                TokenType.NUMBER -> c.number; TokenType.TAG -> c.tag; TokenType.ATTRIBUTE -> c.attribute
                TokenType.INSERTED -> c.inserted; TokenType.DELETED -> c.deleted; TokenType.HUNK -> c.hunk; TokenType.META -> c.meta
            }), a, b)
        }
    }
}

/** Row of chips that switches between sub-views of one viewer (Tree / Formatted / Raw ...). */
@Composable
fun <T> ModeChips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((value, label) in options) {
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

@Composable
fun ParseFailurePanel(format: String, message: String, modifier: Modifier = Modifier) {
    ErrorPanel(
        title = "Could not build the $format view",
        message = "$message\n\nThe Raw view still shows the file exactly as stored.",
        modifier = modifier,
    )
}
