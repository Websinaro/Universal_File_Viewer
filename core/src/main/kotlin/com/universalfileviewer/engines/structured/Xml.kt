package com.universalfileviewer.engines.structured

import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.engines.text.TextLayout

sealed class XmlNode
class XmlAttribute(val name: String, val value: String)
class XmlElement(val name: String, val attributes: List<XmlAttribute>, val children: MutableList<XmlNode> = ArrayList()) : XmlNode()
class XmlText(val text: String) : XmlNode()
class XmlCData(val text: String) : XmlNode()
class XmlComment(val text: String) : XmlNode()
class XmlProcessingInstruction(val target: String, val data: String) : XmlNode()

/** [doctype] is kept as raw text only: it is never interpreted, so no entity or external resource is ever expanded. */
class XmlDocument(val prolog: List<XmlNode>, val doctype: String?, val root: XmlElement)

/**
 * A tolerant, hand-written XML tokenizer/tree builder meant for *viewing*. It deliberately does
 * not implement DTDs, custom entities or external resources (so XXE and "billion laughs" attacks
 * are impossible). Only the five predefined entities and numeric character references are decoded.
 * Whitespace-only text between elements is dropped.
 */
object XmlParser {

    fun parse(reader: SafeByteReader, layout: TextLayout, limits: ParseLimits = ParseLimits()): XmlDocument =
        parse(readWholeText(reader, layout, limits), limits)

    fun parse(text: String, limits: ParseLimits = ParseLimits()): XmlDocument = Impl(text.removePrefix("\uFEFF"), limits).document()

    private class Impl(val s: String, val limits: ParseLimits) {
        var i = 0
        var nodes = 0

        fun fail(msg: String): Nothing = throw positionError(s, i, msg)

        fun document(): XmlDocument {
            val prolog = ArrayList<XmlNode>()
            var doctype: String? = null
            var root: XmlElement? = null
            while (true) {
                skipWs()
                if (i >= s.length) break
                when {
                    s.startsWith("<?", i) -> prolog += pi()
                    s.startsWith("<!--", i) -> { val c = comment(); if (root == null) prolog += c }
                    s.startsWith("<!DOCTYPE", i) || s.startsWith("<!doctype", i) -> doctype = doctype()
                    s.startsWith("<", i) -> {
                        if (root != null) fail("Only one root element is allowed")
                        root = element(0)
                    }
                    else -> fail("Text is not allowed outside the root element")
                }
            }
            return XmlDocument(prolog, doctype, root ?: fail("The document has no root element"))
        }

        fun skipWs() { while (i < s.length && s[i].isWhitespace()) i++ }

        fun count() { if (++nodes > limits.maxNodes) fail("The document has more than ${limits.maxNodes} nodes") }

        fun pi(): XmlNode {
            count()
            val end = s.indexOf("?>", i + 2)
            if (end < 0) fail("Unterminated processing instruction")
            val body = s.substring(i + 2, end)
            i = end + 2
            val target = body.takeWhile { !it.isWhitespace() }
            return XmlProcessingInstruction(target, body.substring(target.length).trim())
        }

        fun comment(): XmlNode {
            count()
            val end = s.indexOf("-->", i + 4)
            if (end < 0) fail("Unterminated comment")
            val c = XmlComment(s.substring(i + 4, end))
            i = end + 3
            return c
        }

        fun doctype(): String {
            val start = i
            var depth = 0
            var quote = 0.toChar()
            while (i < s.length) {
                val c = s[i]
                if (quote != 0.toChar()) { if (c == quote) quote = 0.toChar() }
                else when (c) {
                    '"', '\'' -> quote = c
                    '[' -> depth++
                    ']' -> depth--
                    '>' -> if (depth <= 0) { i++; return s.substring(start, i) }
                }
                i++
            }
            fail("Unterminated DOCTYPE")
        }

        fun name(): String {
            val start = i
            while (i < s.length && !s[i].isWhitespace() && s[i] != '>' && s[i] != '/' && s[i] != '=') i++
            if (i == start) fail("A name was expected")
            return s.substring(start, i)
        }

        fun element(depth: Int): XmlElement {
            if (depth > limits.maxDepth) fail("Nesting is deeper than ${limits.maxDepth} levels")
            count()
            i++ // <
            val tag = name()
            val attrs = ArrayList<XmlAttribute>()
            while (true) {
                skipWs()
                if (i >= s.length) fail("Unterminated tag <$tag>")
                if (s[i] == '>') { i++; break }
                if (s.startsWith("/>", i)) { i += 2; return XmlElement(tag, attrs) }
                val an = name()
                skipWs()
                if (i >= s.length || s[i] != '=') fail("Attribute '$an' has no value")
                i++
                skipWs()
                if (i >= s.length || (s[i] != '"' && s[i] != '\'')) fail("Attribute values must be quoted")
                val q = s[i]
                val end = s.indexOf(q, i + 1)
                if (end < 0) fail("Unterminated attribute value")
                attrs += XmlAttribute(an, decode(s.substring(i + 1, end)))
                i = end + 1
            }
            val el = XmlElement(tag, attrs)
            while (true) {
                if (i >= s.length) fail("Element <$tag> is not closed")
                if (s.startsWith("</", i)) {
                    i += 2
                    val close = name()
                    skipWs()
                    if (i >= s.length || s[i] != '>') fail("Malformed closing tag")
                    i++
                    if (close != tag) fail("Closing tag </$close> does not match <$tag>")
                    return el
                } else if (s.startsWith("<!--", i)) el.children += comment()
                else if (s.startsWith("<![CDATA[", i)) {
                    count()
                    val end = s.indexOf("]]>", i + 9)
                    if (end < 0) fail("Unterminated CDATA section")
                    el.children += XmlCData(s.substring(i + 9, end)); i = end + 3
                } else if (s.startsWith("<?", i)) el.children += pi()
                else if (s[i] == '<') el.children += element(depth + 1)
                else {
                    val end = s.indexOf('<', i).let { if (it < 0) s.length else it }
                    val raw = s.substring(i, end)
                    i = end
                    if (raw.isNotBlank()) { count(); el.children += XmlText(decode(raw)) }
                }
            }
        }

        fun decode(t: String): String {
            if (t.indexOf('&') < 0) return t
            val sb = StringBuilder(t.length)
            var k = 0
            while (k < t.length) {
                val c = t[k]
                if (c != '&') { sb.append(c); k++; continue }
                val semi = t.indexOf(';', k)
                val ent = if (semi in (k + 1)..(k + 10)) t.substring(k + 1, semi) else null
                val rep = when {
                    ent == null -> null
                    ent == "lt" -> "<"; ent == "gt" -> ">"; ent == "amp" -> "&"; ent == "quot" -> "\""; ent == "apos" -> "'"
                    ent.startsWith("#x") || ent.startsWith("#X") -> ent.substring(2).toIntOrNull(16)?.let { codePoint(it) }
                    ent.startsWith("#") -> ent.substring(1).toIntOrNull()?.let { codePoint(it) }
                    else -> null
                }
                if (rep != null) { sb.append(rep); k = semi + 1 } else { sb.append(c); k++ } // unknown entities stay literal
            }
            return sb.toString()
        }

        fun codePoint(cp: Int): String? = if (cp in 1..0x10FFFF && cp !in 0xD800..0xDFFF) String(Character.toChars(cp)) else null
    }
}

object XmlFormatter {
    fun pretty(doc: XmlDocument, indent: Int = 2, maxChars: Int = 2_000_000): FormattedText {
        val sb = StringBuilder()
        for (p in doc.prolog) { node(p, sb, 0, indent); sb.append('\n') }
        doc.doctype?.let { sb.append(it).append('\n') }
        node(doc.root, sb, 0, indent, maxChars)
        return FormattedText(sb.toString(), sb.length > maxChars)
    }

    private fun esc(t: String, attr: Boolean = false): String {
        val sb = StringBuilder(t.length)
        for (c in t) when {
            c == '&' -> sb.append("&amp;"); c == '<' -> sb.append("&lt;"); c == '>' -> sb.append("&gt;")
            attr && c == '"' -> sb.append("&quot;")
            else -> sb.append(c)
        }
        return sb.toString()
    }

    private fun node(n: XmlNode, sb: StringBuilder, level: Int, indent: Int, max: Int = Int.MAX_VALUE) {
        if (sb.length > max) return
        val pad = " ".repeat(level * indent)
        when (n) {
            is XmlText -> sb.append(pad).append(esc(n.text.trim()))
            is XmlCData -> sb.append(pad).append("<![CDATA[").append(n.text).append("]]>")
            is XmlComment -> sb.append(pad).append("<!--").append(n.text).append("-->")
            is XmlProcessingInstruction -> sb.append(pad).append("<?").append(n.target).append(if (n.data.isEmpty()) "" else " ${n.data}").append("?>")
            is XmlElement -> {
                sb.append(pad).append('<').append(n.name)
                for (a in n.attributes) sb.append(' ').append(a.name).append("=\"").append(esc(a.value, true)).append('"')
                if (n.children.isEmpty()) { sb.append("/>"); return }
                if (n.children.size == 1 && n.children[0] is XmlText) {
                    sb.append('>').append(esc((n.children[0] as XmlText).text.trim())).append("</").append(n.name).append('>')
                    return
                }
                sb.append(">\n")
                for (c in n.children) { node(c, sb, level + 1, indent, max); sb.append('\n') }
                sb.append(pad).append("</").append(n.name).append('>')
            }
        }
    }
}
