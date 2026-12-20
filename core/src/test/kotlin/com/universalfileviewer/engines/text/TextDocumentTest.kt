package com.universalfileviewer.engines.text

import com.universalfileviewer.core.encoding.TextEncodingInfo
import com.universalfileviewer.core.fileaccess.InMemoryByteSource
import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.search.SearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextDocumentTest {

    private fun doc(text: String, interval: Int = 4, layout: TextLayout = TextLayout.UTF8, bytes: ByteArray = text.toByteArray()) =
        TextDocument(SafeByteReader(InMemoryByteSource(bytes)), layout, interval)

    private fun TextDocument.texts(first: Long, count: Int) = readLines(first, count).map { it.text }
    private val numbered = (0 until 50).joinToString("") { "line $it\n" }

    @Test
    fun readsWindowsOfLines_acrossCheckpoints() {
        val d = doc(numbered)
        assertEquals(listOf("line 0", "line 1", "line 2"), d.texts(0, 3))
        assertEquals(listOf("line 10", "line 11", "line 12", "line 13", "line 14"), d.texts(10, 5))
        assertEquals(listOf("line 48", "line 49"), d.texts(48, 10))
        assertTrue(d.texts(50, 5).isEmpty())
        assertEquals(7L, d.readLines(7, 1).single().number)
        assertTrue(d.isFullyIndexed || d.indexMore())
        assertEquals(50L, d.lineCount)
    }

    @Test
    fun lineCounting_edgeCases() {
        assertEquals(0L, doc("").lineCount)
        assertEquals(1L, doc("\n").also { it.indexMore() }.lineCount)
        assertEquals(2L, doc("a\nb").also { it.indexMore() }.lineCount)
        assertEquals(2L, doc("a\nb\n").also { it.indexMore() }.lineCount)
        assertEquals(listOf("", "x"), doc("\nx").texts(0, 5))
        assertTrue(doc("").texts(0, 5).isEmpty())
    }

    @Test
    fun crlfIsStripped() {
        assertEquals(listOf("a", "b"), doc("a\r\nb\r\n").texts(0, 5))
    }

    @Test
    fun utf8Bom_isSkipped_andMultiByteTextDecodes() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "héllo\nwörld\n".toByteArray()
        val d = TextDocument(SafeByteReader(InMemoryByteSource(bytes)), TextLayout.of(TextEncodingInfo("UTF-8", 1.0, 3)), 4)
        val lines = d.readLines(0, 5)
        assertEquals(listOf("héllo", "wörld"), lines.map { it.text })
        assertEquals(3L, lines[0].startOffset)
    }

    @Test
    fun utf16Text_isIndexedByCodeUnit() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "alpha\nbeta\ngamma\n".toByteArray(Charsets.UTF_16LE)
        val layout = TextLayout.of(TextEncodingInfo("UTF-16LE", 1.0, 2))
        val d = TextDocument(SafeByteReader(InMemoryByteSource(bytes)), layout, 2)
        val lines = d.readLines(0, 10)
        assertEquals(listOf("alpha", "beta", "gamma"), lines.map { it.text })
        assertEquals(listOf(2L, 14L, 24L), lines.map { it.startOffset })
        val be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "one\ntwo\n".toByteArray(Charsets.UTF_16BE)
        val d2 = TextDocument(SafeByteReader(InMemoryByteSource(be)), TextLayout.of(TextEncodingInfo("UTF-16BE", 1.0, 2)), 2)
        assertEquals(listOf("one", "two"), d2.texts(0, 5))
    }

    @Test
    fun veryLongLine_isCutForDisplay() {
        val d = doc("x".repeat(100_000) + "\nshort\n")
        val lines = d.readLines(0, 2)
        assertTrue(lines[0].truncated)
        assertTrue(lines[0].text.length <= TextDocument.MAX_LINE_BYTES)
        assertEquals("short", lines[1].text)
        assertFalse(lines[1].truncated)
        assertEquals(100_001L, lines[1].startOffset)
    }

    @Test
    fun largeFile_isIndexedIncrementally_andWindowsStayCorrect() {
        val text = (0 until 400_000).joinToString("") { "line $it\n" }
        val d = doc(text, interval = 1024)
        assertFalse(d.indexMore(1_000_000))
        assertTrue(d.lineCount in 1..399_999)
        assertEquals(listOf("line 5", "line 6"), d.texts(5, 2))
        // Beyond the indexed part, with no indexing budget: not reachable yet, and no huge scan happens.
        assertTrue(d.readLines(390_000, 2, maxIndexBytes = 1000).isEmpty())
        assertEquals(listOf("line 399990", "line 399991"), d.texts(399_990, 2))
        assertTrue(d.isFullyIndexed)
        assertEquals(400_000L, d.lineCount)
    }

    @Test
    fun offsetsAndPositions_convertBothWays() {
        val d = doc("ab\ncde\nf")
        assertEquals(LineColumn(0, 0), d.offsetToLineColumn(0))
        assertEquals(LineColumn(1, 0), d.offsetToLineColumn(3))
        assertEquals(LineColumn(1, 2), d.offsetToLineColumn(5))
        assertEquals(LineColumn(2, 1), d.offsetToLineColumn(8))
        assertEquals(5L, d.lineColumnToOffset(1, 2))
        assertEquals(6L, d.lineColumnToOffset(1, 99))   // column clamps to the end of the line
        assertNull(d.lineColumnToOffset(9, 0))
        val u = doc("éa\nb")
        assertEquals(LineColumn(0, 1), u.offsetToLineColumn(2))
        assertEquals(2L, u.lineColumnToOffset(0, 1))
    }

    @Test
    fun search_matchesInTheFilesEncoding() {
        val d = doc("alpha\nBeta\nGAMMA\n")
        val hit = d.find("beta", 0, ignoreCase = true) as SearchResult.Found
        assertEquals(6L, hit.offset)
        assertEquals(1L, d.offsetToLineColumn(hit.offset).line)
        assertEquals(SearchResult.NotFound, d.find("beta", 0, ignoreCase = false))
        assertEquals(11L, (d.find("gamma", 0, ignoreCase = true) as SearchResult.Found).offset)

        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "one two three".toByteArray(Charsets.UTF_16LE)
        val u16 = TextDocument(SafeByteReader(InMemoryByteSource(bytes)), TextLayout.of(TextEncodingInfo("UTF-16LE", 1.0, 2)), 4)
        assertEquals(10L, (u16.find("TWO", 0, ignoreCase = true) as SearchResult.Found).offset)
    }
}
