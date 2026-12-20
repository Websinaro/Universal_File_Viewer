@file:OptIn(ExperimentalMaterial3Api::class)

package com.universalfileviewer.features.preview

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.universalfileviewer.data.settings.AppSettings
import com.universalfileviewer.engines.structured.FormattedText
import com.universalfileviewer.engines.structured.ParseLimits
import com.universalfileviewer.engines.structured.StructuredParseException
import com.universalfileviewer.engines.structured.StructuredTooLargeException
import com.universalfileviewer.engines.structured.XmlCData
import com.universalfileviewer.engines.structured.XmlComment
import com.universalfileviewer.engines.structured.XmlDocument
import com.universalfileviewer.engines.structured.XmlElement
import com.universalfileviewer.engines.structured.XmlFormatter
import com.universalfileviewer.engines.structured.XmlNode
import com.universalfileviewer.engines.structured.XmlParser
import com.universalfileviewer.engines.structured.XmlProcessingInstruction
import com.universalfileviewer.engines.structured.XmlText
import com.universalfileviewer.engines.text.Highlighters
import com.universalfileviewer.ui.components.LoadingBox
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

private enum class XmlMode { TREE, FORMATTED, RAW }

private sealed interface XmlLoad {
    data object Loading : XmlLoad
    class Ok(val doc: XmlDocument, val formatted: FormattedText) : XmlLoad
    class Failed(val message: String) : XmlLoad
}

private const val XML_PAGE = 100
private const val XML_ROOT = "0"

@Composable
fun XmlViewer(session: PreviewSession, settings: AppSettings, modifier: Modifier = Modifier) {
    var mode by remember { mutableStateOf(XmlMode.TREE) }
    var load by remember(session) { mutableStateOf<XmlLoad>(XmlLoad.Loading) }

    LaunchedEffect(session) {
        load = try {
            runInterruptible(Dispatchers.IO) {
                val doc = XmlParser.parse(session.reader, session.layout, ParseLimits())
                XmlLoad.Ok(doc, XmlFormatter.pretty(doc))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: StructuredParseException) {
            XmlLoad.Failed(e.message ?: "Invalid XML")
        } catch (e: StructuredTooLargeException) {
            XmlLoad.Failed(e.message ?: "File too large for the structured view")
        } catch (e: Exception) {
            XmlLoad.Failed("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    Column(modifier.fillMaxSize()) {
        ModeChips(listOf(XmlMode.TREE to "Tree", XmlMode.FORMATTED to "Formatted", XmlMode.RAW to "Raw"), mode, { mode = it })
        HorizontalDivider()
        when (mode) {
            XmlMode.RAW -> TextViewer(session, settings, Modifier.weight(1f))
            else -> when (val l = load) {
                XmlLoad.Loading -> LoadingBox("Parsing XML…", Modifier.weight(1f))
                is XmlLoad.Failed -> ParseFailurePanel("XML", l.message, Modifier.weight(1f))
                is XmlLoad.Ok -> if (mode == XmlMode.TREE) {
                    XmlTree(l.doc, settings, Modifier.weight(1f))
                } else {
                    FormattedTextList(l.formatted.text, l.formatted.truncated, Highlighters.forFormat("xml"), settings.textFontSizeSp, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun XmlTree(doc: XmlDocument, settings: AppSettings, modifier: Modifier) {
    var expanded by remember(doc) { mutableStateOf(setOf(XML_ROOT)) }
    var shown by remember(doc) { mutableStateOf(emptyMap<String, Int>()) }
    val rows = remember(doc, expanded, shown) { flattenXml(doc, expanded, shown) }
    TreeList(
        rows = rows, fontSizeSp = settings.textFontSizeSp, listState = rememberLazyListState(),
        onToggle = { id -> expanded = if (id in expanded) expanded - id else expanded + id },
        onMore = { id ->
            val container = id.removeSuffix("#more")
            shown = shown + (container to ((shown[container] ?: XML_PAGE) + XML_PAGE))
        },
        modifier = modifier,
    )
}

private fun clip(s: String, max: Int = 200) = s.replace('\n', ' ').trim().let { if (it.length > max) it.take(max) + "…" else it }

private fun flattenXml(doc: XmlDocument, expanded: Set<String>, shown: Map<String, Int>): List<TreeRow> {
    val out = ArrayList<TreeRow>()

    fun addNode(n: XmlNode, id: String, depth: Int) {
        when (n) {
            is XmlText -> if (n.text.isNotBlank()) out += TreeRow(id, depth, RowKind.LEAF, null, Tone.PLAIN, clip(n.text), Tone.PLAIN)
            is XmlCData -> out += TreeRow(id, depth, RowKind.LEAF, null, Tone.PLAIN, "<![CDATA[" + clip(n.text) + "]]>", Tone.STRING)
            is XmlComment -> out += TreeRow(id, depth, RowKind.LEAF, null, Tone.PLAIN, "<!--" + clip(n.text) + "-->", Tone.COMMENT)
            is XmlProcessingInstruction -> out += TreeRow(id, depth, RowKind.LEAF, null, Tone.PLAIN, "<?${n.target} ${clip(n.data)}?>", Tone.COMMENT)
            is XmlElement -> {
                val attrs = n.attributes.joinToString("") { " ${it.name}=\"${clip(it.value, 60)}\"" }
                val visibleChildren = n.children.count { !(it is XmlText && it.text.isBlank()) }
                val open = visibleChildren > 0 && id in expanded
                val kind = when {
                    visibleChildren == 0 -> RowKind.LEAF
                    open -> RowKind.BRANCH_EXPANDED
                    else -> RowKind.BRANCH_COLLAPSED
                }
                val text = when {
                    visibleChildren == 0 -> "<${n.name}$attrs/>"
                    open -> "<${n.name}$attrs>"
                    else -> "<${n.name}$attrs>  ($visibleChildren)"
                }
                out += TreeRow(id, depth, kind, null, Tone.PLAIN, text, Tone.TAG)
                if (open) {
                    val limit = shown[id] ?: XML_PAGE
                    for ((i, c) in n.children.withIndex()) {
                        if (i >= limit) break
                        addNode(c, "$id/$i", depth + 1)
                    }
                    if (n.children.size > limit) {
                        out += TreeRow("$id#more", depth + 1, RowKind.MORE, null, Tone.MUTED, "Show more (${n.children.size - limit} remaining)", Tone.MUTED)
                    }
                }
            }
        }
    }

    doc.doctype?.let { out += TreeRow("doctype", 0, RowKind.LEAF, null, Tone.PLAIN, clip(it), Tone.COMMENT) }
    for ((i, p) in doc.prolog.withIndex()) addNode(p, "prolog$i", 0)
    addNode(doc.root, XML_ROOT, 0)
    return out
}
