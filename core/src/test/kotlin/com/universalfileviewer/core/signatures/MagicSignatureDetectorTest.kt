package com.universalfileviewer.core.signatures

import com.universalfileviewer.core.detection.Fixtures
import com.universalfileviewer.core.detection.Fixtures.ascii
import com.universalfileviewer.core.detection.Fixtures.b
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MagicSignatureDetectorTest {

    private fun detect(bytes: ByteArray) = MagicSignatureDetector.detect(bytes, bytes.size.toLong())
    private fun ids(bytes: ByteArray) = detect(bytes).filter { it.isValid }.map { it.formatId }.distinct()

    @Test fun png() = assertEquals(listOf("png"), ids(Fixtures.png()))
    @Test fun jpeg() = assertEquals(listOf("jpeg"), ids(Fixtures.jpeg()))
    @Test fun pdf() = assertEquals(listOf("pdf"), ids(Fixtures.pdf()))
    @Test fun zip() = assertEquals(listOf("zip"), ids(Fixtures.plainZip()))
    @Test fun gif() = assertEquals(listOf("gif"), ids(Fixtures.gif()))
    @Test fun elf() = assertEquals(listOf("elf"), ids(Fixtures.elf()))
    @Test fun glb() = assertEquals(listOf("glb"), ids(Fixtures.glb()))
    @Test fun wasm() = assertEquals(listOf("wasm"), ids(Fixtures.wasm()))
    @Test fun sqlite() = assertEquals(listOf("sqlite"), ids(Fixtures.sqlite()))
    @Test fun tar() = assertEquals(listOf("tar"), ids(Fixtures.tarBlock(ustar = true)))
    @Test fun mp4Brand() = assertEquals(listOf("mp4"), ids(Fixtures.mp4()))
    @Test fun opusIsOgg() = assertEquals(listOf("ogg"), ids(Fixtures.ogg(opus = true)))

    @Test
    fun riffIsToldApartByItsSecondTag() {
        assertEquals(listOf("wav"), ids(Fixtures.wav()))
        assertEquals(listOf("webp"), ids(Fixtures.pad(ascii("RIFF") + b(0, 0, 0, 0) + ascii("WEBP"), 32)))
        assertEquals(listOf("avi"), ids(Fixtures.pad(ascii("RIFF") + b(0, 0, 0, 0) + ascii("AVI "), 32)))
    }

    @Test
    fun javaClassAndMachoUniversalShareAMagicButNotAValidation() {
        assertEquals(listOf("class"), ids(Fixtures.javaClass()))
        assertEquals(listOf("macho"), ids(Fixtures.machoFat()))
    }

    @Test
    fun maskedPatterns_matchOnlyTheMaskedBits() {
        val m = ids(Fixtures.mp3Frame())
        assertEquals(listOf("mp3"), m)
        assertEquals(emptyList<String>(), ids(b(0xFF, 0x00, 0x90, 0x64, 0, 0, 0, 0)))
    }

    @Test
    fun windowedPdfSignature_toleratesLeadingJunk() {
        val bytes = ascii("\n\n junk before header\n") + Fixtures.pdf()
        val m = detect(bytes).single { it.formatId == "pdf" }
        assertTrue(m.isValid)
        assertTrue(m.matchOffset > 0)
    }

    @Test
    fun unknownSignatures_matchNothing() {
        assertTrue(detect(b(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)).isEmpty())
        assertTrue(detect(ByteArray(0)).isEmpty())
    }

    @Test
    fun truncatedSignatures_areReportedAsTruncatedNotAsValid() {
        val m = detect(b(0x89, 0x50, 0x4E, 0x47)).single { it.formatId == "png" }
        assertTrue(m.truncated)
        assertFalse(m.isValid)
        // A prefix of a *prefix* of the signature (one byte) is not evidence of anything.
        assertTrue(detect(b(0x89)).isEmpty())
    }

    @Test
    fun largerFileWithOnlyAPrefixRead_isNotTreatedAsTruncated() {
        val m = MagicSignatureDetector.detect(b(0x89, 0x50, 0x4E, 0x47), fileSize = 1_000_000)
        assertTrue(m.none { it.truncated })
    }

    @Test
    fun aMatchingSignatureIsOnlyAClaim_validatorsCanReject() {
        val badPng = Fixtures.png().also { it[12] = 'X'.code.toByte() }
        val m = detect(badPng).single { it.formatId == "png" }
        assertFalse(m.isValid)
        val badGlb = detect(Fixtures.glb(size = 40, declared = 400)).single { it.formatId == "glb" }
        assertFalse(badGlb.isValid)
    }

    @Test
    fun tarChecksumIsVerified() {
        val t = Fixtures.tarBlock(ustar = true).also { it[0] = 'z'.code.toByte() }
        assertTrue(detect(t).single { it.formatId == "tar" }.validation is Validation.Invalid)
    }
}
