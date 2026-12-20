package com.universalfileviewer.engines.text

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntaxHighlighterTest {

    private fun hl(format: String) = Highlighters.forFormat(format)!!
    private fun spans(format: String, line: String) = hl(format).highlightLine(line).spans
    private fun TokenSpan.text(line: String) = line.substring(start, end)

    @Test
    fun kotlin_keywordNumberAndComment() {
        val line = "val x = 42 // note"
        assertEquals(
            listOf(TokenSpan(0, 3, TokenType.KEYWORD), TokenSpan(8, 10, TokenType.NUMBER), TokenSpan(11, 18, TokenType.COMMENT)),
            spans("kotlin", line),
        )
    }

    @Test
    fun strings_withEscapes_andUnterminated() {
        val line = "print(\"a\\\"b\") + 'c'"
        val s = spans("py", line)
        assertEquals(listOf("\"a\\\"b\"", "'c'"), s.filter { it.type == TokenType.STRING }.map { it.text(line) })
        val open = spans("js", "let s = \"never closed")
        assertEquals(TokenType.STRING, open.last().type)
    }

    @Test
    fun blockComments_carryStateAcrossLines() {
        val h = hl("kotlin")
        val a = h.highlightLine("/* start")
        assertNotEquals(LineHighlighter.STATE_NONE, a.endState)
        val b = h.highlightLine("middle", a.endState)
        assertEquals(listOf(TokenSpan(0, 6, TokenType.COMMENT)), b.spans)
        val c = h.highlightLine("end */ val", b.endState)
        assertEquals(listOf(TokenSpan(0, 6, TokenType.COMMENT), TokenSpan(7, 10, TokenType.KEYWORD)), c.spans)
        assertEquals(LineHighlighter.STATE_NONE, c.endState)
    }

    @Test
    fun pythonTripleQuotedStrings_spanLines() {
        val h = hl("py")
        val a = h.highlightLine("x = \"\"\"abc")
        assertEquals(TokenType.STRING, a.spans.last().type)
        assertNotEquals(LineHighlighter.STATE_NONE, a.endState)
        val b = h.highlightLine("def\"\"\" + y", a.endState)
        assertEquals(TokenSpan(0, 6, TokenType.STRING), b.spans.first())
        assertEquals(LineHighlighter.STATE_NONE, b.endState)
    }

    @Test
    fun sql_isCaseInsensitive() {
        val line = "SELECT name FROM t -- c"
        assertEquals(
            listOf(TokenSpan(0, 6, TokenType.KEYWORD), TokenSpan(12, 16, TokenType.KEYWORD), TokenSpan(19, 23, TokenType.COMMENT)),
            spans("sql", line),
        )
        assertEquals(TokenType.KEYWORD, spans("sql", "select 1").first().type)
    }

    @Test
    fun json_literalsStringsNumbers() {
        val line = "{\"a\": [true, null, -1.5e3]}"
        val kinds = spans("json", line).map { it.type to it.text(line) }
        assertTrue(kinds.contains(TokenType.STRING to "\"a\""))
        assertTrue(kinds.contains(TokenType.KEYWORD to "true"))
        assertTrue(kinds.contains(TokenType.KEYWORD to "null"))
        assertTrue(kinds.contains(TokenType.NUMBER to "1.5e3"))
    }

    @Test
    fun markup_tagsAttributesAndComments() {
        val line = "<div class=\"a\">text</div>"
        val s = spans("html", line)
        assertEquals(TokenSpan(0, 4, TokenType.TAG), s[0])
        assertEquals(TokenSpan(5, 10, TokenType.ATTRIBUTE), s[1])
        assertEquals(TokenSpan(11, 14, TokenType.STRING), s[2])
        assertEquals(TokenSpan(14, 15, TokenType.TAG), s[3])
        val h = hl("xml")
        val c = h.highlightLine("<!-- open")
        assertEquals(TokenType.COMMENT, c.spans.single().type)
        assertEquals(listOf(TokenSpan(0, 3, TokenType.COMMENT)), h.highlightLine("-->", c.endState).spans.take(1).map { TokenSpan(it.start, it.end, it.type) })
    }

    @Test
    fun diff_linesByPrefix() {
        val h = hl("diff")
        assertEquals(TokenType.INSERTED, h.highlightLine("+added").spans.single().type)
        assertEquals(TokenType.DELETED, h.highlightLine("-removed").spans.single().type)
        assertEquals(TokenType.HUNK, h.highlightLine("@@ -1,2 +1,2 @@").spans.single().type)
        assertEquals(TokenType.META, h.highlightLine("+++ b/file").spans.single().type)
        assertTrue(h.highlightLine(" context").spans.isEmpty())
    }

    @Test
    fun windowHighlighting_usesWarmUpToRecoverState() {
        val h = hl("kotlin")
        val lines = listOf("still comment", "end */ fun")
        val cold = Highlighters.highlightWindow(h, lines)
        assertTrue(cold[0].isEmpty())
        val warm = Highlighters.highlightWindow(h, lines, warmUp = listOf("/* begin"))
        assertEquals(TokenType.COMMENT, warm[0].single().type)
        assertEquals(TokenType.KEYWORD, warm[1].last().type)
    }

    @Test
    fun registryCoversTheSpecifiedLanguages_andLeavesPlainTextAlone() {
        val ids = listOf(
            "kotlin", "java", "c", "cpp", "c-header", "hpp", "cs", "go", "rust", "php", "sql", "sh", "bat", "ps1", "yaml", "toml",
            "ini", "cfg", "conf", "properties", "env", "diff", "dockerfile", "makefile", "js", "ts", "jsx", "tsx", "py", "css",
            "html", "xml", "json",
        )
        for (id in ids) assertNotNull(id, Highlighters.forFormat(id))
        assertNull(Highlighters.forFormat("txt"))
        assertNull(Highlighters.forFormat("csv"))
    }

    @Test
    fun enormousLinesAreSkipped_andGarbageNeverThrowsOrHangs() {
        val h = hl("js")
        assertTrue(h.highlightLine("a".repeat(LineHighlighter.MAX_HIGHLIGHT_LINE + 1)).spans.isEmpty())
        val rnd = Random(7)
        val alphabet = "ab9_\"'/*#<>-=!\\ \t`{}[]();:.\u00E9"
        for (id in listOf("kotlin", "py", "html", "sql", "bat", "yaml", "json", "diff")) {
            val hh = hl(id)
            var state = 0
            repeat(300) {
                val line = String(CharArray(rnd.nextInt(80)) { alphabet[rnd.nextInt(alphabet.length)] })
                val r = hh.highlightLine(line, state)
                state = r.endState
                for (s in r.spans) assertTrue(s.start in 0..s.end && s.end <= line.length)
            }
        }
    }
}
