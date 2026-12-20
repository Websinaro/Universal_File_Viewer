package com.universalfileviewer.core.encoding

import com.universalfileviewer.core.classification.ContentClassifier
import com.universalfileviewer.core.classification.ContentKind
import com.universalfileviewer.core.detection.Fixtures.b
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EncodingAndClassifierTest {

    private fun enc(bytes: ByteArray, complete: Boolean = true) = EncodingDetector.detect(bytes, complete)

    @Test fun utf8Bom() = assertEquals(TextEncodingInfo("UTF-8", 1.0, 3), enc(b(0xEF, 0xBB, 0xBF, 0x41)))
    @Test fun utf16LeBom() = assertEquals("UTF-16LE", enc(b(0xFF, 0xFE, 0x41, 0x00))!!.name)
    @Test fun utf16BeBom() = assertEquals("UTF-16BE", enc(b(0xFE, 0xFF, 0x00, 0x41))!!.name)
    @Test fun utf32LeBomIsNotMistakenForUtf16() = assertEquals("UTF-32LE", enc(b(0xFF, 0xFE, 0, 0, 0x41, 0, 0, 0))!!.name)

    @Test
    fun pureAscii() = assertEquals("US-ASCII", enc("hello\n".toByteArray())!!.name)

    @Test
    fun utf8WithMultiByteCharacters() = assertEquals("UTF-8", enc("héllo wörld € 日本".toByteArray(Charsets.UTF_8))!!.name)

    @Test
    fun utf8CutInTheMiddleOfACharacter_isStillUtf8_whenTheSampleIsAPrefix() {
        val full = "aaaaaaaaaa日".toByteArray(Charsets.UTF_8)
        val cut = full.copyOf(full.size - 1)
        assertEquals("UTF-8", enc(cut, complete = false)!!.name)
        // If the sample is the whole file, a dangling lead byte is a real error.
        assertEquals("windows-1252", enc(cut, complete = true)!!.name)
    }

    @Test
    fun utf16WithoutBom_isRecognisedByItsNulPattern() {
        assertEquals("UTF-16LE", enc("hello world, plain text".toByteArray(Charsets.UTF_16LE))!!.name)
        assertEquals("UTF-16BE", enc("hello world, plain text".toByteArray(Charsets.UTF_16BE))!!.name)
    }

    @Test
    fun legacyEightBitText_getsALowConfidenceGuess() {
        val e = enc("caf\u00E9 cr\u00E8me".toByteArray(Charsets.ISO_8859_1))!!
        assertEquals("windows-1252", e.name)
        assertTrue(e.confidence < 0.5)
    }

    @Test
    fun nulBytesWithoutUtf16Pattern_meanBinary() = assertNull(enc(b(1, 2, 0, 3, 0, 0, 9, 8, 7, 0)))

    // ---- classifier ----------------------------------------------------------------------

    @Test
    fun classifier_plainText() {
        val c = ContentClassifier.classify("Just some plain text.\r\nSecond line.\n".toByteArray())
        assertEquals(ContentKind.TEXT, c.kind)
        assertEquals("US-ASCII", c.encoding!!.name)
    }

    @Test
    fun classifier_utf8() {
        val c = ContentClassifier.classify("Grüße aus Köln – 你好".toByteArray(Charsets.UTF_8))
        assertEquals(ContentKind.TEXT, c.kind)
        assertEquals("UTF-8", c.encoding!!.name)
    }

    @Test
    fun classifier_utf16() {
        val bom = b(0xFF, 0xFE) + "Hello, wide world\n".toByteArray(Charsets.UTF_16LE)
        val c = ContentClassifier.classify(bom)
        assertEquals(ContentKind.TEXT, c.kind)
        assertEquals("UTF-16LE", c.encoding!!.name)
    }

    @Test
    fun classifier_randomBytesAreBinary() {
        val data = ByteArray(2048).also { Random(42).nextBytes(it) }
        assertEquals(ContentKind.BINARY, ContentClassifier.classify(data).kind)
    }

    @Test
    fun classifier_controlHeavyDataIsBinary() {
        val data = ByteArray(500) { (it % 7 + 1).toByte() }
        assertEquals(ContentKind.BINARY, ContentClassifier.classify(data).kind)
    }

    @Test
    fun classifier_emptyFile() {
        val c = ContentClassifier.classify(ByteArray(0))
        assertEquals(ContentKind.EMPTY, c.kind)
        assertNull(c.encoding)
    }
}
