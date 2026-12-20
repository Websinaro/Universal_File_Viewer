package com.universalfileviewer.engines.hex

import com.universalfileviewer.core.fileaccess.InMemoryByteSource
import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.fileaccess.SyntheticByteSource
import com.universalfileviewer.core.search.ByteSearcher
import com.universalfileviewer.core.search.SearchLimits
import com.universalfileviewer.core.search.SearchResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HexAndSearchTest {

    private fun reader(bytes: ByteArray) = SafeByteReader(InMemoryByteSource(bytes))
    private val seq = ByteArray(100) { it.toByte() }
    private fun found(r: SearchResult) = (r as SearchResult.Found).offset

    // ---- hex engine ----------------------------------------------------------------------

    @Test
    fun rows_haveOffsetsHexAndAscii() {
        val e = HexViewerEngine(reader(seq), 16)
        assertEquals(7L, e.rowCount)
        val rows = e.readRows(0, 2)
        assertEquals(listOf(0L, 16L), rows.map { it.offset })
        assertEquals("00 01 02 03 04 05 06 07 08 09 0A 0B 0C 0D 0E 0F", rows[0].hexText(16))
        assertEquals("................", rows[0].asciiText())
        assertEquals("ABCDEFGHIJKLMNOP", HexViewerEngine(reader(ByteArray(16) { (0x41 + it).toByte() })).readRows(0, 1)[0].asciiText())
    }

    @Test
    fun shortLastRow_isPaddedSoColumnsStayAligned() {
        val e = HexViewerEngine(reader(seq), 16)
        val last = e.readRows(6, 5).single()
        assertEquals(4, last.bytes.size)
        assertEquals(16 * 3 - 1, last.hexText(16).length)
        assertEquals(4, last.asciiText().length)
    }

    @Test
    fun configurableBytesPerRow() {
        val e = HexViewerEngine(reader(seq), 8)
        assertEquals(13L, e.rowCount)
        assertEquals(8, e.readRows(1, 1).single().bytes.size)
        assertThrows(IllegalArgumentException::class.java) { HexViewerEngine(reader(seq), 3) }
        assertThrows(IllegalArgumentException::class.java) { HexViewerEngine(reader(seq), 65) }
    }

    @Test
    fun jumpToOffset() {
        val e = HexViewerEngine(reader(seq), 16)
        assertEquals(2L, e.rowOf(35))
        assertEquals(3, e.columnOf(35))
        assertThrows(IllegalArgumentException::class.java) { e.rowOf(100) }
        assertThrows(IllegalArgumentException::class.java) { e.rowOf(-1) }
        assertTrue(e.readRows(50, 3).isEmpty())
        assertEquals("000000FF", e.formatOffset(255))
    }

    @Test
    fun hugeFile_jumpsAndReadsOnlyTheRequestedRows() {
        val source = SyntheticByteSource(5L shl 30)
        val e = HexViewerEngine(SafeByteReader(source), 16)
        val last = e.readRows(e.rowCount - 1, 1).single()
        assertEquals((5L shl 30) - 16, last.offset)
        assertEquals(16, last.bytes.size)
        assertEquals(16L, source.bytesServed)
        assertEquals(9, e.offsetWidth)
    }

    @Test
    fun parseHexPattern() {
        assertArrayEquals(byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()), HexViewerEngine.parseHexPattern("DE AD be ef"))
        assertArrayEquals(byteArrayOf(0xDE.toByte(), 0xAD.toByte()), HexViewerEngine.parseHexPattern("0xDE,0xAD"))
        assertArrayEquals(byteArrayOf(0xDE.toByte(), 0xAD.toByte()), HexViewerEngine.parseHexPattern("de:ad"))
        assertArrayEquals(byteArrayOf(0x01, 0x23), HexViewerEngine.parseHexPattern("0123"))
        assertNull(HexViewerEngine.parseHexPattern(""))
        assertNull(HexViewerEngine.parseHexPattern("ABC"))
        assertNull(HexViewerEngine.parseHexPattern("GG"))
    }

    // ---- search --------------------------------------------------------------------------

    @Test
    fun hexAndAsciiSearch_forwardAndBackward() {
        val data = ByteArray(200).also {
            "Hello".toByteArray().copyInto(it, 10)
            "hello".toByteArray().copyInto(it, 150)
        }
        val e = HexViewerEngine(reader(data))
        assertEquals(10L, found(e.findAscii("Hello", 0)))
        assertEquals(150L, found(e.findAscii("hello", 0)))
        assertEquals(10L, found(e.findAscii("HELLO", 0, ignoreCase = true)))
        assertEquals(150L, found(e.findAscii("HELLO", 11, ignoreCase = true)))
        assertEquals(150L, found(e.findAscii("hello", 199, forward = false)))
        assertEquals(10L, found(e.findAscii("hello", 149, forward = false, ignoreCase = true)))
        assertEquals(SearchResult.NotFound, e.findAscii("hello", 9, forward = false, ignoreCase = true))
        assertEquals(SearchResult.NotFound, e.findAscii("absent", 0))
        assertEquals(10L, found(e.findBytes("Hello".toByteArray(), 0)))
    }

    @Test
    fun matchesSpanningChunkBoundaries_areFound() {
        val data = ByteArray(20_000) { 'a'.code.toByte() }
        "NEEDLE".toByteArray().copyInto(data, 4096 - 3)
        "NEEDLE".toByteArray().copyInto(data, 12_288 - 2)
        val limits = SearchLimits(chunkSize = 4096)
        val r = reader(data)
        assertEquals(4093L, found(ByteSearcher.find(r, "NEEDLE".toByteArray(), 0, limits = limits)))
        assertEquals(12_286L, found(ByteSearcher.find(r, "NEEDLE".toByteArray(), 5000, limits = limits)))
        assertEquals(12_286L, found(ByteSearcher.find(r, "NEEDLE".toByteArray(), 19_999, forward = false, limits = limits)))
        assertEquals(4093L, found(ByteSearcher.find(r, "NEEDLE".toByteArray(), 12_285, forward = false, limits = limits)))
        assertEquals(SearchResult.NotFound, ByteSearcher.find(r, "NEEDLE".toByteArray(), 4092, forward = false, limits = limits))
    }

    @Test
    fun alignment_skipsMatchesOnOddOffsets() {
        val data = ByteArray(64).also { "AB".toByteArray().copyInto(it, 11); "AB".toByteArray().copyInto(it, 20) }
        assertEquals(20L, found(ByteSearcher.find(reader(data), "AB".toByteArray(), 0, alignment = 2)))
        assertEquals(11L, found(ByteSearcher.find(reader(data), "AB".toByteArray(), 0)))
    }

    @Test
    fun searchOnAHugeFile_isBoundedAndResumable() {
        val source = SyntheticByteSource(5L shl 30)
        val r = SafeByteReader(source)
        // Consecutive bytes of the synthetic file differ by 31, so four zero bytes never occur.
        val limits = SearchLimits(maxBytesScanned = 1L shl 20)
        val first = ByteSearcher.find(r, byteArrayOf(0, 0, 0, 0), 0, limits = limits)
        assertTrue(first is SearchResult.LimitReached)
        val resume = (first as SearchResult.LimitReached).resumeOffset
        assertTrue(resume in (1L shl 20)..(2L shl 20))
        assertTrue(source.bytesServed < 3L shl 20)
        assertTrue(ByteSearcher.find(r, byteArrayOf(0, 0, 0, 0), resume, limits = limits) is SearchResult.LimitReached)
    }

    @Test
    fun invalidSearchRequests_areRejected() {
        val r = reader(seq)
        assertThrows(IllegalArgumentException::class.java) { ByteSearcher.find(r, ByteArray(0), 0) }
        assertThrows(IllegalArgumentException::class.java) { ByteSearcher.find(r, ByteArray(300), 0) }
        assertThrows(IllegalArgumentException::class.java) { ByteSearcher.find(r, byteArrayOf(1), -1) }
        assertEquals(SearchResult.NotFound, ByteSearcher.find(r, byteArrayOf(1), 500))
    }
}
