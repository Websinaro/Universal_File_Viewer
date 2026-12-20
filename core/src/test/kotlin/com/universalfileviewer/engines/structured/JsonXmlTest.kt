package com.universalfileviewer.engines.structured

import com.universalfileviewer.core.fileaccess.InMemoryByteSource
import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.engines.text.TextLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonXmlTest {

    private fun json(s: String, comments: Boolean = false) = JsonParser.parse(s, allowComments = comments)
    private fun obj(n: JsonNode) = n as JsonObject

    // ---- JSON ----------------------------------------------------------------------------

    @Test
    fun json_parsesAllValueTypes() {
        val root = obj(json("""{"s":"hi","n":-12.5e3,"t":true,"f":false,"z":null,"a":[1,2,{"k":"v"}],"o":{}}"""))
        assertEquals(listOf("s", "n", "t", "f", "z", "a", "o"), root.members.map { it.key })
        assertEquals("hi", (root.members[0].value as JsonString).value)
        assertEquals("-12.5e3", (root.members[1].value as JsonNumber).raw)
        assertEquals(JsonNull, root.members[4].value)
        val arr = root.members[5].value as JsonArray
        assertEquals(3, arr.childCount)
        assertEquals("array", arr.typeName)
        assertEquals("{1 key}", arr.items[2].summary())
        assertEquals("[3 items]", arr.summary())
        assertEquals("{}", JsonFormatter.pretty(root.members[6].value).text)
    }

    @Test
    fun json_stringEscapes() {
        val s = (json("\"a\\n\\t\\\"\\\\\\u00e9\\ud83d\\ude00\"") as JsonString).value
        assertEquals("a\n\t\"\\é😀", s)
        assertEquals("\"a\\n\\\"\"", JsonFormatter.quote("a\n\""))
    }

    @Test
    fun json_rejectsMalformedInput_withPositions() {
        val bad = listOf("", "{", "[1,]", "{\"a\":}", "{\"a\" 1}", "01", "1.", "-", "tru", "\"abc", "[1] x", "{'a':1}", "\"a\nb\"", "\"\\x\"")
        for (b in bad) assertThrows(b, StructuredParseException::class.java) { json(b) }
        val e = assertThrows(StructuredParseException::class.java) { json("{\n  \"a\": ?\n}") }
        assertEquals(2, e.line)
        assertTrue(e.message!!.contains("line 2"))
    }

    @Test
    fun json_enforcesDepthAndNodeLimits() {
        val deep = "[".repeat(200) + "]".repeat(200)
        assertThrows(StructuredParseException::class.java) { JsonParser.parse(deep) }
        assertEquals(1, (JsonParser.parse("[".repeat(100) + "]".repeat(100)) as JsonArray).childCount)
        assertThrows(StructuredParseException::class.java) { JsonParser.parse("[1,2,3,4,5]", ParseLimits(maxNodes = 3)) }
    }

    @Test
    fun json_tooLargeFilesAreRefusedBeforeReading() {
        val r = SafeByteReader(InMemoryByteSource(ByteArray(2000) { ' '.code.toByte() }))
        assertThrows(StructuredTooLargeException::class.java) { JsonParser.parse(r, TextLayout.UTF8, ParseLimits(maxBytes = 1000)) }
    }

    @Test
    fun json_commentsOnlyWhenAsked_bomAccepted_duplicatesKept() {
        assertThrows(StructuredParseException::class.java) { json("// c\n{}") }
        assertEquals(0, obj(json("// c\n/* d */ {}", comments = true)).members.size)
        assertEquals(1, obj(json("\uFEFF{\"a\":1}")).members.size)
        assertEquals(2, obj(json("{\"a\":1,\"a\":2}")).members.size)
    }

    @Test
    fun json_prettyPrintRoundTrips_andTruncates() {
        val n = json("{\"a\":[1,2,{\"b\":null}],\"c\":\"x\"}")
        val pretty = JsonFormatter.pretty(n).text
        assertEquals("{\n  \"a\": [\n    1,\n    2,\n    {\n      \"b\": null\n    }\n  ],\n  \"c\": \"x\"\n}", pretty)
        assertEquals(pretty, JsonFormatter.pretty(json(pretty)).text)
        val big = json("[" + (1..1000).joinToString(",") + "]")
        val cut = JsonFormatter.pretty(big, maxChars = 200)
        assertTrue(cut.truncated)
        assertFalse(JsonFormatter.pretty(n).truncated)
    }

    @Test
    fun json_searchAndArrayPaging() {
        val n = json("{\"name\":\"Alice\",\"items\":[{\"name\":\"bob\"},{\"id\":7}],\"odd key\":true}")
        val hits = JsonSearch.find(n, "ALICE")
        assertEquals(listOf("$.name"), hits.map { it.path })
        assertEquals(listOf("$.name", "$.items[0].name"), JsonSearch.find(n, "name").filter { it.isKey }.map { it.path })
        assertEquals("$[\"odd key\"]", JsonSearch.find(n, "odd").single().path)
        assertEquals(1, JsonSearch.find(n, "7").size)
        val arr = json("[0,1,2,3,4,5]") as JsonArray
        assertEquals(listOf("3", "4"), arr.slice(3, 2).map { (it as JsonNumber).raw })
        assertTrue(arr.slice(10, 5).isEmpty())
    }

    @Test
    fun json_largeArrayParsesQuickly() {
        val text = "[" + (0 until 200_000).joinToString(",") { "{\"i\":$it}" } + "]"
        val start = System.nanoTime()
        assertEquals(200_000, (json(text) as JsonArray).childCount)
        assertTrue((System.nanoTime() - start) < 5_000_000_000L)
    }

    // ---- XML -----------------------------------------------------------------------------

    @Test
    fun xml_buildsATree() {
        val doc = XmlParser.parse("""<?xml version="1.0"?><!-- c --><root a="1" b='two'><child>text</child><empty/><![CDATA[<raw>]]></root>""")
        assertEquals(2, doc.prolog.size)
        val root = doc.root
        assertEquals("root", root.name)
        assertEquals(listOf("a" to "1", "b" to "two"), root.attributes.map { it.name to it.value })
        assertEquals(3, root.children.size)
        assertEquals("text", ((root.children[0] as XmlElement).children.single() as XmlText).text)
        assertEquals("<raw>", (root.children[2] as XmlCData).text)
    }

    @Test
    fun xml_decodesOnlyPredefinedEntities_andNeverExpandsDefinitions() {
        val doc = XmlParser.parse("<a t=\"&lt;&quot;\">&amp;&#65;&#x42;&foo;</a>")
        assertEquals("<\"", doc.root.attributes.single().value)
        assertEquals("&AB&foo;", (doc.root.children.single() as XmlText).text)
        val attack = XmlParser.parse("<!DOCTYPE a [<!ENTITY x \"boom\"><!ENTITY y \"&x;&x;&x;\">]><a>&y;</a>")
        assertEquals("&y;", (attack.root.children.single() as XmlText).text)
        assertTrue(attack.doctype!!.contains("ENTITY"))
        val external = XmlParser.parse("<!DOCTYPE a SYSTEM \"file:///etc/passwd\"><a>&ext;</a>")
        assertEquals("&ext;", (external.root.children.single() as XmlText).text)
    }

    @Test
    fun xml_dropsWhitespaceBetweenElements() {
        val doc = XmlParser.parse("<a>\n  <b/>\n  <c/>\n</a>")
        assertEquals(2, doc.root.children.size)
    }

    @Test
    fun xml_rejectsMalformedDocuments() {
        val bad = listOf("", "text", "<a>", "<a></b>", "<a b=1/>", "<a b=\"1/>", "<a/><b/>", "<a><!-- x</a>", "<a><![CDATA[x</a>", "<a b>")
        for (b in bad) assertThrows(b, StructuredParseException::class.java) { XmlParser.parse(b) }
        assertThrows(StructuredParseException::class.java) { XmlParser.parse("<a>".repeat(200) + "</a>".repeat(200)) }
    }

    @Test
    fun xml_prettyPrintsAndRoundTrips() {
        val doc = XmlParser.parse("<r a=\"x&amp;y\"><i>1</i><i>2</i><e/></r>")
        val pretty = XmlFormatter.pretty(doc).text
        assertEquals("<r a=\"x&amp;y\">\n  <i>1</i>\n  <i>2</i>\n  <e/>\n</r>", pretty)
        assertEquals(pretty, XmlFormatter.pretty(XmlParser.parse(pretty)).text)
    }
}
