package com.universalfileviewer.core.detection

import com.universalfileviewer.core.detection.Fixtures.ascii
import com.universalfileviewer.core.fileaccess.BlockingSource
import com.universalfileviewer.core.fileaccess.ByteSource
import com.universalfileviewer.core.fileaccess.InMemoryByteSource
import com.universalfileviewer.core.fileaccess.ReadLimits
import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.fileaccess.SyntheticByteSource
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import com.universalfileviewer.core.fileaccess.UnknownSizeSource
import com.universalfileviewer.core.metadata.FileMetadataExtractor
import com.universalfileviewer.core.metadata.RawFileInfo
import java.util.Random
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class UniversalFileAnalyzerTest {

    private fun md(name: String, size: Long) = FileMetadataExtractor.extract(RawFileInfo("content://t/$name", name, size))

    /** A multi-gigabyte "file": a real PNG header followed by synthetic data; counts bytes served. */
    private class HugePng(override val size: Long) : ByteSource {
        private val header = Fixtures.png()
        private val inner = SyntheticByteSource(size)
        val bytesServed get() = inner.bytesServed
        override val isRandomAccess = true
        override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
            if (position < header.size) {
                val n = minOf(length, header.size - position.toInt())
                System.arraycopy(header, position.toInt(), buffer, offset, n)
                return n
            }
            return inner.read(position, buffer, offset, length)
        }
        override fun close() = inner.close()
    }

    @Test
    fun hugeFile_isAnalysedFromBoundedReads() {
        val source = HugePng(6L shl 30)
        SafeByteReader(source).use { r ->
            val info = UniversalFileAnalyzer().analyzeBlocking(md("huge.png", source.size), r)
            assertEquals("png", info.detectedFormat.id)
            assertEquals(6L shl 30, info.fileSize)
            assertTrue("read ${source.bytesServed} bytes", source.bytesServed <= 64 * 1024 + 4 * 1024)
        }
    }

    @Test
    fun unknownSize_isHandled() {
        SafeByteReader(UnknownSizeSource(InMemoryByteSource(Fixtures.png()))).use { r ->
            val info = UniversalFileAnalyzer().analyzeBlocking(md("a.png", UNKNOWN_SIZE), r)
            assertEquals("png", info.detectedFormat.id)
            assertEquals(UNKNOWN_SIZE, info.fileSize)
        }
    }

    @Test
    fun asyncAnalysis_matchesBlockingAnalysis() = runBlocking {
        val bytes = Fixtures.docx()
        SafeByteReader(InMemoryByteSource(bytes)).use { r ->
            val a = UniversalFileAnalyzer()
            val blocking = a.analyzeBlocking(md("a.docx", bytes.size.toLong()), r)
            val viaCoroutine = a.analyze(md("a.docx", bytes.size.toLong()), r)
            assertEquals(blocking.detectedFormat.id, viaCoroutine.detectedFormat.id)
            assertEquals(blocking.status, viaCoroutine.status)
        }
    }

    @Test(timeout = 10_000)
    fun analysisTimesOut_onAHangingSource() {
        val reader = SafeByteReader(BlockingSource())
        try {
            runBlocking { UniversalFileAnalyzer().analyze(md("a.bin", 100), reader, timeoutMillis = 100) }
            fail("expected a timeout")
        } catch (expected: TimeoutCancellationException) {
            // interrupted long before the source's 60 s sleep ended
        }
    }

    // ---- malformed input and resource limits ---------------------------------------------

    @Test
    fun malformedInput_neverThrows() {
        val rnd = Random(1234)
        val prefixes = listOf(
            Fixtures.png(), Fixtures.jpeg(), Fixtures.pdf(), Fixtures.docx(), Fixtures.elf(), Fixtures.glb(), Fixtures.pe(),
            Fixtures.tarBlock(true), Fixtures.ole2(), Fixtures.sqlite(), Fixtures.mp4(), Fixtures.wav(), Fixtures.ogg(true),
        )
        repeat(400) { i ->
            val prefix = prefixes[i % prefixes.size]
            val cut = rnd.nextInt(prefix.size + 1)
            val tailLen = rnd.nextInt(600)
            val tail = ByteArray(tailLen).also { rnd.nextBytes(it) }
            val data = prefix.copyOf(cut) + tail
            if (rnd.nextBoolean() && data.isNotEmpty()) data[rnd.nextInt(data.size)] = rnd.nextInt().toByte()
            val info = Fixtures.analyze("fuzz${i % 7}.bin", data)
            assertTrue(info.confidence in 0.0..1.0)
        }
    }

    @Test
    fun zipWithAbsurdCentralDirectorySize_isRejectedWithoutAllocating() {
        val z = Fixtures.plainZip()
        val eocd = (z.size - 22 downTo 0).first { z[it] == 'P'.code.toByte() && z[it + 1] == 'K'.code.toByte() && z[it + 2].toInt() == 5 }
        z[eocd + 12] = 0xFF.toByte(); z[eocd + 13] = 0xFF.toByte(); z[eocd + 14] = 0xFF.toByte(); z[eocd + 15] = 0x7F
        val info = Fixtures.analyze("bomb.zip", z)
        assertEquals(DetectionStatus.CORRUPTED, info.status)
    }

    @Test
    fun zipEntryClaimingGigabytesOfData_isNeverExtracted() {
        val z = Fixtures.plainZip()
        // Patch the "uncompressed size" of the first central-directory entry to 4 GiB - 1.
        val cd = (0 until z.size - 4).first { z[it] == 'P'.code.toByte() && z[it + 1] == 'K'.code.toByte() && z[it + 2].toInt() == 1 && z[it + 3].toInt() == 2 }
        for (k in 24..27) z[cd + k] = 0xFF.toByte()
        val start = System.nanoTime()
        val info = Fixtures.analyze("big.zip", z)
        assertEquals("zip", info.detectedFormat.id)
        assertEquals(DetectionStatus.KNOWN, info.status)
        assertTrue("took too long", (System.nanoTime() - start) < 2_000_000_000L)
    }

    @Test
    fun smallReadLimitsAreHonoured() {
        val limits = ReadLimits(maxSingleReadBytes = 8 * 1024)
        SafeByteReader(InMemoryByteSource(ascii("hello ".repeat(5000))), limits).use { r ->
            val info = UniversalFileAnalyzer(headBytes = 8 * 1024, tailBytes = 1024).analyzeBlocking(md("a.txt", r.size), r)
            assertEquals("txt", info.detectedFormat.id)
        }
    }
}
