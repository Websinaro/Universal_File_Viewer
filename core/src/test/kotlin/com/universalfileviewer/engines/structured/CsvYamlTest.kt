package com.universalfileviewer.engines.structured

import com.universalfileviewer.core.fileaccess.InMemoryByteSource
import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.engines.text.TextLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvYamlTest {

    private fun table(text: String, delimiter: Char = ',', interval: Int = 4) =
        CsvTable(SafeByteReader(InMemoryByteSource(text.toByteArray())), TextLayout.UTF8, delimiter, interval)

    @Test
    fun recordParser_handlesQuotingRules() {
        assertEquals(listOf("a", "b,c", "d"), CsvRecordParser.split("a,\"b,c\",d", ','))
        assertEquals(listOf("say \"hi\"", "x"), CsvRecordParser.split("\"say \"\"hi\"\"\",x", ','))
        assertEquals(listOf("", "", ""), CsvRecordParser.split(",,", ','))
        assertEquals(listOf("a", ""), CsvRecordParser.split("a,", ','))
        assertEquals(listOf("line1\nline2", "2"), CsvRecordParser.split("\"line1\nline2\",2", ','))
        assertEquals(listOf("5\" pipe", "x"), CsvRecordParser.split("5\" pipe,x", ','))
        assertEquals(listOf(""), CsvRecordParser.split("", ','))
    }

    @Test
    fun table_quotedLineBreaksDoNotSplitRecords() {
        val t = table("a,b\n\"x\ny\",2\n3,4")
        val page = t.readRecords(0, 10)
        assertEquals(listOf(listOf("a", "b"), listOf("x\ny", "2"), listOf("3", "4")), page.rows)
        assertTrue(page.reachedEnd)
        t.indexMore()
        assertEquals(3L, t.recordCount)
    }

    @Test
    fun table_pagesThroughManyRows_acrossCheckpoints() {
        val text = (0 until 1000).joinToString("\n") { "r$it,${it * 2},\"q $it\"" } + "\n"
        val t = table(text, interval = 8)
        assertEquals(listOf(listOf("r500", "1000", "q 500"), listOf("r501", "1002", "q 501")), t.readRecords(500, 2).rows)
        assertEquals(listOf("r997", "r998", "r999"), t.readRecords(997, 10).rows.map { it[0] })
        assertTrue(t.readRecords(1000, 5).rows.isEmpty())
        assertEquals(1000L, t.recordCount)
        assertEquals(3, t.columnCount())
    }

    @Test
    fun table_edgeCases() {
        assertEquals(0L, table("").recordCount)
        assertTrue(table("").readRecords(0, 5).rows.isEmpty())
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d")), table("a,b\r\nc,d\r\n").readRecords(0, 5).rows)
        assertEquals(listOf(listOf("a"), listOf("b")), table("a\nb").readRecords(0, 5).rows)
        val big = table("x," + "y".repeat(5000) + "\n").readRecords(0, 1)
        assertTrue(big.truncated)
        assertEquals(CsvTable.MAX_CELL_CHARS, big.rows[0][1].length)
    }

    @Test
    fun table_headerGuess() {
        assertTrue(table("name,age\nbob,30\namy,25\n").guessHasHeader())
        assertFalse(table("1,2\n3,4\n").guessHasHeader())
        assertFalse(table("a,a\n1,2\n").guessHasHeader())
    }

    @Test
    fun dialectDetection() {
        assertEquals(';', CsvDialect.detect("a;b;c\n1;2;3\n4;5;6\n"))
        assertEquals('\t', CsvDialect.detect("a\tb\n1\t2\n"))
        assertEquals('|', CsvDialect.detect("a|b|c\n1|2|3\n"))
        assertEquals(',', CsvDialect.detect("a,b\n1,2\n"))
        assertEquals(',', CsvDialect.detect("just one line"))
        assertEquals(',', CsvDialect.detect("a,\"b;c\"\n1,\"2;3\"\n"))
    }

    @Test
    fun table_rejectsUnsupportedSetups() {
        val bytes = "a,b\n".toByteArray(Charsets.UTF_16LE)
        val utf16 = TextLayout(Charsets.UTF_16LE, 2, false, 0)
        assertThrows(IllegalArgumentException::class.java) { CsvTable(SafeByteReader(InMemoryByteSource(bytes)), utf16, ',') }
        assertThrows(IllegalArgumentException::class.java) { table("a", delimiter = '"') }
    }

    @Test
    fun yamlOutline_findsKeysByIndentation() {
        val yaml = """
            # comment
            name: demo
            server:
              host: localhost
              ports:
                - 80
                - 443
              tls:
                enabled: true
            items:
              - id: 1
                label: first
            """.trimIndent().lines()
        val o = YamlOutline.extract(yaml)
        assertEquals(listOf("name", "server", "host", "ports", "tls", "enabled", "items", "id", "label"), o.map { it.key })
        assertEquals(listOf(0, 0, 1, 1, 1, 2, 0, 1, 1), o.map { it.depth })
        assertEquals(1, o[0].line)
        assertTrue(YamlOutline.extract(listOf("not: yaml: really", "- just a list")).isNotEmpty())
        assertEquals(2, YamlOutline.extract((0 until 10).map { "k$it: v" }, maxEntries = 2).size)
    }
}
