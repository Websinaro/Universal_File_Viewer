package com.universalfileviewer.engines.structured

import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.engines.text.TextLayout

sealed class JsonNode
class JsonMember(val key: String, val value: JsonNode)
class JsonObject(val members: List<JsonMember>) : JsonNode()
class JsonArray(val items: List<JsonNode>) : JsonNode()
class JsonString(val value: String) : JsonNode()
/** The number exactly as written, so no precision is lost. */
class JsonNumber(val raw: String) : JsonNode()
class JsonBoolean(val value: Boolean) : JsonNode()
data object JsonNull : JsonNode()

val JsonNode.typeName: String
    get() = when (this) {
        is JsonObject -> "object"; is JsonArray -> "array"; is JsonString -> "string"
        is JsonNumber -> "number"; is JsonBoolean -> "boolean"; JsonNull -> "null"
    }

val JsonNode.childCount: Int
    get() = when (this) { is JsonObject -> members.size; is JsonArray -> items.size; else -> 0 }

/** One-line description for a collapsed tree row, e.g. `{3 keys}`, `[12 items]`, `"text"`. */
fun JsonNode.summary(maxChars: Int = 80): String = when (this) {
    is JsonObject -> "{${members.size} ${if (members.size == 1) "key" else "keys"}}"
    is JsonArray -> "[${items.size} ${if (items.size == 1) "item" else "items"}]"
    is JsonString -> JsonFormatter.quote(value).let { if (it.length > maxChars) it.take(maxChars) + "…\"" else it }
    is JsonNumber -> raw
    is JsonBoolean -> value.toString()
    JsonNull -> "null"
}

/** Items [from, from+count) of an array, for paging through very large arrays. */
fun JsonArray.slice(from: Int, count: Int): List<JsonNode> {
    require(from >= 0 && count >= 0) { "from and count cannot be negative" }
    return if (from >= items.size) emptyList() else items.subList(from, minOf(items.size, from + count))
}

/**
 * Strict JSON parser (RFC 8259) with hard limits on size, depth and node count. Duplicate keys are
 * kept in order. With [allowComments], `//` and `/* */` comments are skipped (JSONC).
 */
object JsonParser {

    fun parse(reader: SafeByteReader, layout: TextLayout, limits: ParseLimits = ParseLimits(), allowComments: Boolean = false): JsonNode =
        parse(readWholeText(reader, layout, limits), limits, allowComments)

    fun parse(text: String, limits: ParseLimits = ParseLimits(), allowComments: Boolean = false): JsonNode {
        val p = Impl(text.removePrefix("\uFEFF"), limits, allowComments)
        return p.parseDocument()
    }

    private class Impl(val s: String, val limits: ParseLimits, val comments: Boolean) {
        var i = 0
        var nodes = 0

        fun fail(msg: String): Nothing = throw positionError(s, i, msg)

        fun parseDocument(): JsonNode {
            skipWs()
            if (i >= s.length) fail("The document is empty")
            val v = value(0)
            skipWs()
            if (i < s.length) fail("Unexpected content after the JSON value")
            return v
        }

        fun skipWs() {
            while (i < s.length) {
                val c = s[i]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++
                else if (comments && c == '/' && i + 1 < s.length && s[i + 1] == '/') {
                    while (i < s.length && s[i] != '\n') i++
                } else if (comments && c == '/' && i + 1 < s.length && s[i + 1] == '*') {
                    val end = s.indexOf("*/", i + 2)
                    if (end < 0) fail("Unterminated comment")
                    i = end + 2
                } else break
            }
        }

        fun value(depth: Int): JsonNode {
            if (depth > limits.maxDepth) fail("Nesting is deeper than ${limits.maxDepth} levels")
            if (++nodes > limits.maxNodes) fail("The document has more than ${limits.maxNodes} values")
            if (i >= s.length) fail("Unexpected end of input")
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> JsonString(string())
                't' -> literal("true", JsonBoolean(true))
                'f' -> literal("false", JsonBoolean(false))
                'n' -> literal("null", JsonNull)
                else -> if (c == '-' || c in '0'..'9') number() else fail("Unexpected character '$c'")
            }
        }

        fun literal(word: String, v: JsonNode): JsonNode {
            if (!s.startsWith(word, i)) fail("Invalid literal")
            i += word.length
            return v
        }

        fun obj(depth: Int): JsonNode {
            i++ // {
            val members = ArrayList<JsonMember>()
            skipWs()
            if (i < s.length && s[i] == '}') { i++; return JsonObject(members) }
            while (true) {
                skipWs()
                if (i >= s.length || s[i] != '"') fail("Expected a string key")
                val key = string()
                skipWs()
                if (i >= s.length || s[i] != ':') fail("Expected ':' after the key")
                i++
                skipWs()
                members += JsonMember(key, value(depth + 1))
                skipWs()
                if (i >= s.length) fail("Unterminated object")
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; return JsonObject(members) }
                fail("Expected ',' or '}'")
            }
        }

        fun arr(depth: Int): JsonNode {
            i++ // [
            val items = ArrayList<JsonNode>()
            skipWs()
            if (i < s.length && s[i] == ']') { i++; return JsonArray(items) }
            while (true) {
                skipWs()
                items += value(depth + 1)
                skipWs()
                if (i >= s.length) fail("Unterminated array")
                if (s[i] == ',') { i++; continue }
                if (s[i] == ']') { i++; return JsonArray(items) }
                fail("Expected ',' or ']'")
            }
        }

        fun string(): String {
            i++ // opening quote
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) fail("Unterminated string")
                val c = s[i]
                when {
                    c == '"' -> { i++; return sb.toString() }
                    c < ' ' -> fail("Unescaped control character in string")
                    c == '\\' -> {
                        i++
                        if (i >= s.length) fail("Unterminated escape")
                        when (val e = s[i]) {
                            '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000C'); 'n' -> sb.append('\n')
                            'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 >= s.length) fail("Truncated \\u escape")
                                var v = 0
                                for (k in 1..4) {
                                    val d = Character.digit(s[i + k], 16)
                                    if (d < 0) fail("Invalid \\u escape")
                                    v = v * 16 + d
                                }
                                sb.append(v.toChar())
                                i += 4
                            }
                            else -> fail("Invalid escape '\\$e'")
                        }
                        i++
                    }
                    else -> { sb.append(c); i++ }
                }
            }
        }

        fun number(): JsonNode {
            val start = i
            if (s[i] == '-') i++
            if (i >= s.length) fail("Invalid number")
            if (s[i] == '0') i++
            else if (s[i] in '1'..'9') { while (i < s.length && s[i] in '0'..'9') i++ }
            else fail("Invalid number")
            if (i < s.length && s[i] == '.') {
                i++
                if (i >= s.length || s[i] !in '0'..'9') fail("Invalid number: digits expected after '.'")
                while (i < s.length && s[i] in '0'..'9') i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (i >= s.length || s[i] !in '0'..'9') fail("Invalid number: digits expected in exponent")
                while (i < s.length && s[i] in '0'..'9') i++
            }
            return JsonNumber(s.substring(start, i))
        }
    }
}

class FormattedText(val text: String, val truncated: Boolean)

object JsonFormatter {
    fun quote(s: String): String {
        val sb = StringBuilder(s.length + 2).append('"')
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c < ' ' -> sb.append(String.format("\\u%04x", c.code))
            else -> sb.append(c)
        }
        return sb.append('"').toString()
    }

    /** Pretty-prints [node], stopping (and saying so) after [maxChars] characters. */
    fun pretty(node: JsonNode, indent: Int = 2, maxChars: Int = 2_000_000): FormattedText {
        val sb = StringBuilder()
        val full = write(node, sb, indent, 0, maxChars)
        return FormattedText(sb.toString(), !full)
    }

    private fun write(n: JsonNode, sb: StringBuilder, indent: Int, level: Int, max: Int): Boolean {
        if (sb.length > max) return false
        when (n) {
            is JsonObject -> {
                if (n.members.isEmpty()) { sb.append("{}"); return true }
                sb.append("{\n")
                n.members.forEachIndexed { idx, m ->
                    sb.append(" ".repeat((level + 1) * indent)).append(quote(m.key)).append(": ")
                    if (!write(m.value, sb, indent, level + 1, max)) return false
                    sb.append(if (idx < n.members.size - 1) ",\n" else "\n")
                }
                sb.append(" ".repeat(level * indent)).append('}')
            }
            is JsonArray -> {
                if (n.items.isEmpty()) { sb.append("[]"); return true }
                sb.append("[\n")
                n.items.forEachIndexed { idx, v ->
                    sb.append(" ".repeat((level + 1) * indent))
                    if (!write(v, sb, indent, level + 1, max)) return false
                    sb.append(if (idx < n.items.size - 1) ",\n" else "\n")
                }
                sb.append(" ".repeat(level * indent)).append(']')
            }
            is JsonString -> sb.append(quote(n.value))
            is JsonNumber -> sb.append(n.raw)
            is JsonBoolean -> sb.append(n.value)
            JsonNull -> sb.append("null")
        }
        return true
    }
}

class JsonSearchHit(val path: String, val isKey: Boolean, val preview: String)

object JsonSearch {
    /** Finds keys and scalar values containing [query] (at most [maxResults] hits, depth-first). */
    fun find(root: JsonNode, query: String, ignoreCase: Boolean = true, maxResults: Int = 1000): List<JsonSearchHit> {
        require(query.isNotEmpty()) { "The search text is empty" }
        val hits = ArrayList<JsonSearchHit>()
        fun matches(t: String) = t.contains(query, ignoreCase)
        fun walk(n: JsonNode, path: String) {
            if (hits.size >= maxResults) return
            when (n) {
                is JsonObject -> for (m in n.members) {
                    val p = path + keyPath(m.key)
                    if (matches(m.key)) hits += JsonSearchHit(p, true, m.key)
                    walk(m.value, p)
                }
                is JsonArray -> n.items.forEachIndexed { idx, v -> walk(v, "$path[$idx]") }
                is JsonString -> if (matches(n.value)) hits += JsonSearchHit(path, false, n.summary())
                is JsonNumber -> if (matches(n.raw)) hits += JsonSearchHit(path, false, n.raw)
                is JsonBoolean -> if (matches(n.value.toString())) hits += JsonSearchHit(path, false, n.value.toString())
                JsonNull -> if (matches("null")) hits += JsonSearchHit(path, false, "null")
            }
        }
        walk(root, "$")
        return hits
    }

    private fun keyPath(k: String) = if (k.isNotEmpty() && k.all { it.isLetterOrDigit() || it == '_' } && !k[0].isDigit()) ".$k" else "[${JsonFormatter.quote(k)}]"
}
