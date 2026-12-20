package com.universalfileviewer.core.fileaccess

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SafeByteReaderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun fileWith(bytes: ByteArray, name: String = "sample.bin"): File =
        tmp.newFile(name).also { it.writeBytes(bytes) }

    private val alphabet = ByteArray(256) { it.toByte() }

    // ---- first bytes / ranges -------------------------------------------------------------

    @Test
    fun readFirstBytes_returnsPrefix() {
        SafeByteReader.forFile(fileWith(alphabet)).use { r ->
            assertArrayEquals(byteArrayOf(0, 1, 2, 3), r.readFirstBytes(4))
        }
    }

    @Test
    fun readFirstBytes_countLargerThanFile_returnsWholeSmallFile() {
        SafeByteReader.forFile(fileWith(byteArrayOf(9, 8, 7))).use { r ->
            assertArrayEquals(byteArrayOf(9, 8, 7), r.readFirstBytes(1000))
        }
    }

    @Test
    fun readFirstBytes_zeroCount_returnsEmpty() {
        SafeByteReader.forFile(fileWith(alphabet)).use { r ->
            assertEquals(0, r.readFirstBytes(0).size)
        }
    }

    @Test
    fun readRange_returnsSpecificWindow() {
        SafeByteReader.forFile(fileWith(alphabet)).use { r ->
            assertArrayEquals(byteArrayOf(100, 101, 102), r.readRange(100, 3))
        }
    }

    @Test
    fun readRange_clampsAtEndOfFile() {
        SafeByteReader.forFile(fileWith(alphabet)).use { r ->
            assertArrayEquals(byteArrayOf(-2, -1), r.readRange(254, 50))
        }
    }

    @Test
    fun readRange_offsetEqualToSize_returnsEmpty() {
        SafeByteReader.forFile(fileWith(alphabet)).use { r ->
            assertEquals(0, r.readRange(256, 10).size)
        }
    }

    @Test
    fun readRange_negativeOffset_throws() {
        SafeByteReader.forFile(fileWith(alphabet)).use { r ->
            assertThrows(IllegalArgumentException::class.java) { r.readRange(-1, 4) }
        }
    }

    @Test
    fun readRange_negativeCount_throws() {
        SafeByteReader.forFile(fileWith(alphabet)).use { r ->
            assertThrows(IllegalArgumentException::class.java) { r.readRange(0, -4) }
            assertThrows(IllegalArgumentException::class.java) { r.readFirstBytes(-1) }
        }
    }

    @Test
    fun readRange_offsetBeyondEnd_throwsOutOfBounds() {
        SafeByteReader.forFile(fileWith(alphabet)).use { r ->
            val e = assertThrows(ReadOutOfBoundsException::class.java) { r.readRange(257, 1) }
            assertEquals(257L, e.offset)
            assertEquals(256L, e.size)
        }
    }

    @Test
    fun readLastBytes_returnsTail() {
        SafeByteReader.forFile(fileWith(alphabet)).use { r ->
            assertArrayEquals(byteArrayOf(-3, -2, -1), r.readLastBytes(3))
            assertEquals(256, r.readLastBytes(10_000).size)
        }
    }

    // ---- empty file -----------------------------------------------------------------------

    @Test
    fun emptyFile_allReadsReturnEmpty_andOffsetOneIsOutOfBounds() {
        SafeByteReader.forFile(fileWith(ByteArray(0), "empty.bin")).use { r ->
            assertEquals(0L, r.size)
            assertEquals(0, r.readFirstBytes(16).size)
            assertEquals(0, r.readRange(0, 16).size)
            assertEquals(0, r.readLastBytes(16).size)
            assertThrows(ReadOutOfBoundsException::class.java) { r.readRange(1, 1) }
        }
    }

    // ---- large files ----------------------------------------------------------------------

    @Test
    fun largeSyntheticFile_readsWindowsBeyond4GiB_withoutLoadingTheFile() {
        val size = 5L shl 30 // 5 GiB
        val source = SyntheticByteSource(size)
        SafeByteReader(source).use { r ->
            assertEquals(size, r.size)

            val at = 4L shl 30
            val window = r.readRange(at, 64)
            for (i in 0 until 64) assertEquals(SyntheticByteSource.byteAt(at + i), window[i])

            val tail = r.readLastBytes(8)
            for (i in 0 until 8) assertEquals(SyntheticByteSource.byteAt(size - 8 + i), tail[i])

            assertEquals(64L + 8L, source.bytesServed)
        }
    }

    @Test
    fun largeSyntheticFile_oversizedRequestIsRejectedBeforeAllocating() {
        SafeByteReader(SyntheticByteSource(5L shl 30)).use { r ->
            val e = assertThrows(ReadLimitExceededException::class.java) { r.readFirstBytes(Int.MAX_VALUE) }
            assertEquals(ReadLimits.DEFAULT_MAX_SINGLE_READ_BYTES.toLong(), e.limit)
        }
    }

    @Test
    fun customLimit_isEnforced() {
        val limits = ReadLimits(maxSingleReadBytes = 10)
        SafeByteReader(InMemoryByteSource(alphabet), limits).use { r ->
            assertEquals(10, r.readFirstBytes(10).size)
            assertThrows(ReadLimitExceededException::class.java) { r.readFirstBytes(11) }
        }
    }

    @Test
    fun largeSparseRealFile_over2GiB_isReadable() {
        assumeFalse("sparse files are not reliable on Windows", System.getProperty("os.name").lowercase().contains("win"))
        val size = (1L shl 31) + 1024 // just over Int.MAX_VALUE
        val file = tmp.newFile("sparse.bin")
        try {
            RandomAccessFile(file, "rw").use { raf ->
                raf.setLength(size)
                raf.seek(size - 4)
                raf.write(byteArrayOf(1, 2, 3, 4))
            }
        } catch (e: IOException) {
            assumeNoException("cannot create a sparse fixture on this file system", e)
        }
        SafeByteReader.forFile(file).use { r ->
            assertEquals(size, r.size)
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), r.readLastBytes(4))
            assertArrayEquals(ByteArray(4), r.readRange(1L shl 31, 4))
        }
    }

    // ---- source behaviour -----------------------------------------------------------------

    @Test
    fun shortReadsFromTheSource_areAssembledIntoOneResult() {
        val source = SyntheticByteSource(size = 1000, maxChunk = 3)
        SafeByteReader(source).use { r ->
            val bytes = r.readRange(10, 20)
            assertEquals(20, bytes.size)
            for (i in 0 until 20) assertEquals(SyntheticByteSource.byteAt(10L + i), bytes[i])
        }
    }

    @Test
    fun sourceThatReturnsZeroBytes_failsInsteadOfLooping() {
        SafeByteReader(StalledSource()).use { r ->
            assertThrows(IOException::class.java) { r.readFirstBytes(10) }
        }
    }

    @Test
    fun unknownSize_readsUntilEndOfData_andRejectsLastBytes() {
        SafeByteReader(UnknownSizeSource(InMemoryByteSource(alphabet))).use { r ->
            assertFalse(r.isSizeKnown)
            assertEquals(UNKNOWN_SIZE, r.size)
            assertEquals(256, r.readFirstBytes(1000).size)
            assertThrows(UnknownSizeException::class.java) { r.readLastBytes(4) }
        }
    }

    @Test
    fun unknownSize_stillEnforcesTheReadLimit() {
        val limits = ReadLimits(maxSingleReadBytes = 8)
        SafeByteReader(UnknownSizeSource(InMemoryByteSource(alphabet)), limits).use { r ->
            assertThrows(ReadLimitExceededException::class.java) { r.readFirstBytes(9) }
        }
    }

    @Test
    fun closedReader_rejectsFurtherReads_andClosesTheSource() {
        val source = SyntheticByteSource(100)
        val reader = SafeByteReader(source)
        reader.close()
        assertTrue(source.closed)
        assertThrows(SourceClosedException::class.java) { reader.readFirstBytes(1) }
    }

    @Test
    fun fileSource_missingFile_throwsFileNotFound() {
        assertThrows(java.io.FileNotFoundException::class.java) {
            ByteSources.forFile(File(tmp.root, "does-not-exist"))
        }
    }

    @Test
    fun fileSource_directory_isRejected() {
        assertThrows(NotAFileException::class.java) { ByteSources.forFile(tmp.newFolder("dir")) }
    }

    // ---- async, cancellation, timeouts ----------------------------------------------------

    @Test
    fun asyncReads_returnTheSameBytesAsBlockingReads() = runBlocking {
        SafeByteReader(InMemoryByteSource(alphabet)).use { r ->
            assertArrayEquals(r.readRange(5, 5), r.readRangeAsync(5, 5))
            assertArrayEquals(r.readFirstBytes(5), r.readFirstBytesAsync(5))
            assertArrayEquals(r.readLastBytes(5), r.readLastBytesAsync(5))
        }
    }

    @Test(timeout = 10_000)
    fun asyncRead_timesOut_andInterruptsTheBlockedRead() {
        val reader = SafeByteReader(BlockingSource())
        try {
            runBlocking { reader.readRangeAsync(0, 4, timeoutMillis = 100) }
            fail("expected a timeout")
        } catch (expected: TimeoutCancellationException) {
            // the blocked read was interrupted, so we got here long before the 60 s sleep ended
        }
    }

    // ---- security: strictly read-only -----------------------------------------------------

    @Test
    fun readingNeverModifiesTheFile_evenWhenItIsReadOnly() {
        val file = fileWith(alphabet)
        val before = file.readBytes()
        assertTrue(file.setReadOnly())
        val modifiedBefore = file.lastModified()

        SafeByteReader.forFile(file).use { r ->
            r.readFirstBytes(64)
            r.readRange(100, 50)
            r.readLastBytes(10)
        }

        assertArrayEquals(before, file.readBytes())
        assertEquals(modifiedBefore, file.lastModified())
        assertEquals(before.size.toLong(), file.length())
    }

    @Test
    fun byteSourceInterface_exposesNoMutatingOperation() {
        val names = ByteSource::class.java.methods.map { it.name }.toSet()
        val forbidden = listOf("write", "delete", "truncate", "rename", "set", "append", "put")
        assertTrue("unexpected members: $names", names.none { n -> forbidden.any { n.startsWith(it) } })
    }

    @Test
    fun corruptedInput_isJustBytes_noParsingHappensAtThisLayer() {
        val garbage = ByteArray(4096) { (it * 197 xor 0x5A).toByte() }
        SafeByteReader.forFile(fileWith(garbage)).use { r ->
            assertArrayEquals(garbage.copyOfRange(100, 200), r.readRange(100, 100))
        }
    }
}
