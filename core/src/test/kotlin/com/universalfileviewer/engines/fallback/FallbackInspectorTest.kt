package com.universalfileviewer.engines.fallback

import com.universalfileviewer.core.fileaccess.InMemoryByteSource
import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.fileaccess.SyntheticByteSource
import com.universalfileviewer.core.detection.PreviewType
import com.universalfileviewer.core.previewresolver.PreviewCandidate
import com.universalfileviewer.core.previewresolver.PreviewResolver
import com.universalfileviewer.core.detection.DetectionStatus
import com.universalfileviewer.core.signatures.FormatRegistry
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FallbackInspectorTest {

    private fun inspect(bytes: ByteArray) = FallbackInspector.inspect(SafeByteReader(InMemoryByteSource(bytes)))

    @Test
    fun randomData_hasHighEntropy() {
        val r = inspect(ByteArray(100_000).also { Random(5).nextBytes(it) })
        assertTrue(r.entropy > 7.9)
        assertTrue(r.verdict.contains("entropy"))
        assertEquals(5, r.topBytes.size)
    }

    @Test
    fun zeros_haveZeroEntropy_andAreReportedAsSparse() {
        val r = inspect(ByteArray(4096))
        assertEquals(0.0, r.entropy, 0.0001)
        assertEquals(1.0, r.nulRatio, 0.0001)
        assertTrue(r.verdict.contains("zero"))
        assertEquals(0, r.topBytes.single().value)
    }

    @Test
    fun emptyFile() {
        val r = inspect(ByteArray(0))
        assertEquals(0, r.sampledBytes)
        assertEquals("The file is empty", r.verdict)
    }

    @Test
    fun stringsAreExtracted_asciiAndUtf16() {
        val data = ByteArray(300)
        "hello world".toByteArray().copyInto(data, 20)
        "wide string".toByteArray(Charsets.UTF_16LE).copyInto(data, 100)
        "ab".toByteArray().copyInto(data, 200) // too short
        val s = FallbackInspector.strings(data)
        assertEquals(listOf(20L to "hello world", 100L to "wide string"), s.map { it.offset to it.text })
        assertEquals(listOf(false, true), s.map { it.utf16 })
    }

    @Test
    fun headerHexIsShown_andLimitsAreHonoured() {
        val src = SyntheticByteSource(5L shl 30)
        val r = FallbackInspector.inspect(SafeByteReader(src), sampleBytes = 64 * 1024)
        assertEquals(64 * 1024, r.sampledBytes)
        assertEquals(5L shl 30, r.fileSize)
        assertEquals(64 * 3 - 1, r.headHex.length)
        assertTrue(src.bytesServed <= 64 * 1024)
        assertTrue(r.strings.size <= 200)
    }

    @Test
    fun printableTextWithoutAFormat_isSaidSo() {
        assertTrue(inspect("plain words only, nothing special".toByteArray()).verdict.contains("printable"))
    }

    @Test
    fun engineAvailabilitySet_routesTextAndStructureButNotMedia() {
        val resolver = PreviewResolver(PreviewResolver.TEXT_AND_BINARY_ENGINES)
        fun route(id: String) = resolver.resolve(PreviewCandidate(FormatRegistry.require(id), DetectionStatus.KNOWN, 0.98)).type
        assertEquals(PreviewType.JSON_TREE, route("json"))
        assertEquals(PreviewType.TABLE, route("csv"))
        assertEquals(PreviewType.TEXT, route("kotlin"))
        assertEquals(PreviewType.HEX, route("binary"))
        assertEquals(PreviewType.FALLBACK_HEX, route("png"))
    }
}
