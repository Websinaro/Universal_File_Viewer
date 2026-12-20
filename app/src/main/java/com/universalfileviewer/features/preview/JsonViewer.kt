@file:OptIn(ExperimentalMaterial3Api::class)

package com.universalfileviewer.features.preview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.universalfileviewer.data.settings.AppSettings
import com.universalfileviewer.engines.structured.FormattedText
import com.universalfileviewer.engines.structured.JsonArray
import com.universalfileviewer.engines.structured.JsonBoolean
import com.universalfileviewer.engines.structured.JsonFormatter
import com.universalfileviewer.engines.structured.JsonNode
import com.universalfileviewer.engines.structured.JsonNull
import com.universalfileviewer.engines.structured.JsonNumber
import com.universalfileviewer.engines.structured.JsonObject
import com.universalfileviewer.engines.structured.JsonParser
import com.universalfileviewer.engines.structured.JsonSearch
import com.universalfileviewer.engines.structured.JsonSearchHit
import com.universalfileviewer.engines.structured.JsonString
import com.universalfileviewer.engines.structured.ParseLimits
import com.universalfileviewer.engines.structured.StructuredParseException
import com.universalfileviewer.engines.structured.StructuredTooLargeException
import com.universalfileviewer.engines.structured.childCount
import com.universalfileviewer.engines.structured.summary
import com.universalfileviewer.engines.text.Highlighters
import com.universalfileviewer.ui.components.LoadingBox
import com.universalfileviewer.ui.theme.MonoFamily
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

private enum class JsonMode { TREE, FORMATTED, RAW }

private sealed interface JsonLoad {
    data object Loading : JsonLoad
    class Ok(val root: JsonNode, val formatted: FormattedText) : JsonLoad
    class Failed(val message: String) : JsonLoad
}

private const val PAGE = 100

@Composable
fun JsonViewer(session: PreviewSession, settings: AppSettings, modifier: Modifier = Modifier) {
    var mode by remember { mutableStateOf(JsonMode.TREE) }
    var load by remember(session) { mutableStateOf<JsonLoad>(JsonLoad.Loading) }

    LaunchedEffect(session) {
        load = try {
            runInterruptible(Dispatchers.IO) {
                val root = JsonParser.parse(session.reader, session.layout, ParseLimits(), allowComments = session.metadata.extension == "jsonc")
                JsonLoad.Ok(root, JsonFormatter.pretty(root))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: StructuredParseException) {
            JsonLoad.Failed(e.message ?: "Invalid JSON")
        } catch (e: StructuredTooLargeException) {
            JsonLoad.Failed(e.message ?: "File too large for the structured view")
        } catch (e: Exception) {
            JsonLoad.Failed("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    Column(modifier.fillMaxSize()) {
        ModeChips(listOf(JsonMode.TREE to "Tree", JsonMode.FORMATTED to "Formatted", JsonMode.RAW to "Raw"), mode, { mode = it })
        HorizontalDivider()
        when (mode) {
            JsonMode.RAW -> TextViewer(session, settings, Modifier.weight(1f))
            else -> when (val l = load) {
                JsonLoad.Loading -> LoadingBox("Parsing JSON…", Modifier.weight(1f))
                is JsonLoad.Failed -> ParseFailurePanel("JSON", l.message, Modifier.weight(1f))
                is JsonLoad.Ok -> if (mode == JsonMode.TREE) {
                    JsonTree(l.root, settings, Modifier.weight(1f))
                } else {
                    FormattedTextList(l.formatted.text, l.formatted.truncated, Highlighters.forFormat("json"), settings.textFontSizeSp, Modifier.weight(1f))
                }
            }
        }
    }
}

private const val ROOT = "$"

@Composable
private fun JsonTree(root: JsonNode, settings: AppSettings, modifier: Modifier) {
    var expanded by remember(root) { mutableStateOf(setOf(ROOT)) }
    var shown by remember(root) { mutableStateOf(emptyMap<String, Int>()) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<JsonSearchHit>?>(null) }
    var scrollTarget by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val rows = remember(root, expanded, shown) { flattenJson(root, expanded, shown) }

    LaunchedEffect(scrollTarget, rows) {
        val t = scrollTarget
        if (t != null) {
            val idx = rows.indexOfFirst { it.id == t }
            if (idx >= 0) { listState.scrollToItem(idx); scrollTarget = null }
        }
    }

    fun runSearch() {
        if (query.isEmpty()) return
        scope.launch {
            hits = try {
                runInterruptible(Dispatchers.IO) { JsonSearch.find(root, query) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
        }
    }

    fun reveal(path: String) {
        val (ancestors, indexes) = ancestorsOf(path)
        expanded = expanded + ancestors + ROOT
        val next = shown.toMutableMap()
        for ((anc, idx) in indexes) if (idx >= (next[anc] ?: PAGE)) next[anc] = (idx / PAGE + 1) * PAGE
        shown = next
        scrollTarget = path
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { searchOpen = !searchOpen }) { Icon(Icons.Filled.Search, contentDescription = "Search keys and values") }
            Text(
                "${root.childCount} top-level ${if (root is JsonArray) "items" else if (root is JsonObject) "keys" else "values"}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (searchOpen) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text("Search keys and values") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        TreeList(
            rows = rows, fontSizeSp = settings.textFontSizeSp, listState = listState,
            onToggle = { id -> expanded = if (id in expanded) expanded - id else expanded + id },
            onMore = { id ->
                val container = id.removeSuffix("#more")
                shown = shown + (container to ((shown[container] ?: PAGE) + PAGE))
            },
            modifier = Modifier.weight(1f),
        )
    }

    hits?.let { list ->
        AlertDialog(
            onDismissRequest = { hits = null },
            title = { Text(if (list.isEmpty()) "No matches" else "${list.size}${if (list.size >= 1000) "+" else ""} matches") },
            text = {
                if (list.isEmpty()) Text("Nothing in keys or values contains “$query”.")
                else LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(count = list.size) { i ->
                        val h = list[i]
                        Column(Modifier.fillMaxWidth().clickable { reveal(h.path); hits = null }.padding(vertical = 6.dp)) {
                            Text(h.path, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                            Text((if (h.isKey) "key: " else "") + h.preview, fontFamily = MonoFamily, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { hits = null }) { Text("Close") } },
        )
    }
}

// ---- tree flattening -------------------------------------------------------------------------

private fun keyPath(k: String) =
    if (k.isNotEmpty() && k.all { it.isLetterOrDigit() || it == '_' } && !k[0].isDigit()) ".$k" else "[${JsonFormatter.quote(k)}]"

private fun flattenJson(root: JsonNode, expanded: Set<String>, shown: Map<String, Int>): List<TreeRow> {
    val out = ArrayList<TreeRow>()
    fun leafTone(n: JsonNode) = when (n) {
        is JsonString -> Tone.STRING
        is JsonNumber -> Tone.NUMBER
        is JsonBoolean, JsonNull -> Tone.KEYWORD
        else -> Tone.MUTED
    }
    fun add(path: String, key: String?, node: JsonNode, depth: Int) {
        val isContainer = node is JsonObject || node is JsonArray
        val open = isContainer && path in expanded
        val kind = when {
            !isContainer -> RowKind.LEAF
            open -> RowKind.BRANCH_EXPANDED
            else -> RowKind.BRANCH_COLLAPSED
        }
        out += TreeRow(
            id = path, depth = depth, kind = kind,
            title = key?.let { "$it: " }, titleTone = Tone.KEY,
            value = node.summary(), valueTone = leafTone(node),
        )
        if (!open) return
        val limit = shown[path] ?: PAGE
        when (node) {
            is JsonObject -> {
                for ((i, m) in node.members.withIndex()) {
                    if (i >= limit) break
                    add(path + keyPath(m.key), m.key, m.value, depth + 1)
                }
                if (node.members.size > limit) out += moreRow(path, node.members.size - limit, depth + 1)
            }
            is JsonArray -> {
                for ((i, v) in node.items.withIndex()) {
                    if (i >= limit) break
                    add("$path[$i]", "[$i]", v, depth + 1)
                }
                if (node.items.size > limit) out += moreRow(path, node.items.size - limit, depth + 1)
            }
            else -> {}
        }
    }
    add(ROOT, null, root, 0)
    return out
}

private fun moreRow(container: String, remaining: Int, depth: Int) =
    TreeRow("$container#more", depth, RowKind.MORE, null, Tone.MUTED, "Show more ($remaining remaining)", Tone.MUTED)

/**
 * Splits a path like `$.a["b c"][3].d` into the paths of its ancestors, plus, for array steps,
 * the (ancestor, index) pairs so paged arrays can be widened to include the target.
 */
internal fun ancestorsOf(path: String): Pair<List<String>, List<Pair<String, Int>>> {
    val ancestors = ArrayList<String>()
    val indexes = ArrayList<Pair<String, Int>>()
    var i = 1 // after "$"
    while (i < path.length) {
        ancestors += path.substring(0, i)
        when (path[i]) {
            '.' -> { i++; while (i < path.length && path[i] != '.' && path[i] != '[') i++ }
            '[' -> {
                if (i + 1 < path.length && path[i + 1] == '"') {
                    i += 2
                    while (i < path.length && path[i] != '"') { if (path[i] == '\\') i++; i++ }
                    i += 2 // closing quote and ']'
                } else {
                    val end = path.indexOf(']', i).let { if (it < 0) path.length - 1 else it }
                    path.substring(i + 1, end).toIntOrNull()?.let { indexes += path.substring(0, i) to it }
                    i = end + 1
                }
            }
            else -> i++
        }
    }
    return ancestors to indexes
}
