package com.universalfileviewer.core.fileaccess

import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SequentialStreamByteSourceTest {

    private val data = ByteArray(100) { it.toByte() }

    private class Counter {
        var opens = 0
    }

    private fun source(counter: Counter, maxSkip: Long = 1_000, size: Long = 100) =
        SequentialStreamByteSource(initial = null, size = size, maxSkipBytes = maxSkip) {
            counter.opens++
            ByteArrayInputStream(data)
        }

    private fun SequentialStreamByteSource.readAt(position: Long, length: Int): ByteArray {
        val buf = ByteArray(length)
        val n = read(position, buf, 0, length)
        return if (n < 0) ByteArray(0) else buf.copyOf(n)
    }

    @Test
    fun forwardReads_reuseTheSameStream() {
        val c = Counter()
        source(c).use { s ->
            assertArrayEquals(byteArrayOf(10, 11, 12), s.readAt(10, 3))
            assertArrayEquals(byteArrayOf(13, 14), s.readAt(13, 2))
            assertArrayEquals(byteArrayOf(20), s.readAt(20, 1))
            assertEquals(1, c.opens)
        }
    }

    @Test
    fun backwardRead_reopensTheStream() {
        val c = Counter()
        source(c).use { s ->
            s.readAt(50, 5)
            assertArrayEquals(byteArrayOf(2, 3), s.readAt(2, 2))
            assertEquals(2, c.opens)
        }
    }

    @Test
    fun readingAtOrPastTheEnd_returnsEndOfFile() {
        source(Counter()).use { s ->
            assertEquals(5, s.readAt(95, 10).size)
            assertEquals(0, s.readAt(100, 10).size)
            assertEquals(0, s.readAt(500, 10).size)
        }
    }

    @Test
    fun streamsWhoseSkipDoesNothing_areStillSkippedByReading() {
        val stream = object : ByteArrayInputStream(data) {
            override fun skip(n: Long): Long = 0L
        }
        SequentialStreamByteSource(initial = stream, size = 100) { ByteArrayInputStream(data) }.use { s ->
            assertArrayEquals(byteArrayOf(40, 41), s.readAt(40, 2))
        }
    }

    @Test
    fun skippingTooFarIsRefused() {
        source(Counter(), maxSkip = 10).use { s ->
            assertThrows(NotSeekableException::class.java) { s.readAt(50, 1) }
        }
    }

    @Test
    fun works_underSafeByteReader_withUnknownSize() {
        val c = Counter()
        SafeByteReader(source(c, size = UNKNOWN_SIZE)).use { r ->
            assertArrayEquals(byteArrayOf(20, 21, 22), r.readRange(20, 3))
            assertEquals(2, r.readRange(98, 10).size)
        }
    }

    @Test
    fun closedSource_rejectsReads() {
        val s = source(Counter())
        s.close()
        assertThrows(SourceClosedException::class.java) { s.readAt(0, 1) }
    }
}
