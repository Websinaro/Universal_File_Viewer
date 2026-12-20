package com.universalfileviewer.core.detection

import com.universalfileviewer.core.detection.Fixtures.analyze
import com.universalfileviewer.core.detection.Fixtures.ascii
import com.universalfileviewer.core.detection.Fixtures.b
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class FormatDetectorTest {

    private fun DetectedFileInfo.hasWarning(part: String) = warnings.any { it.contains(part) }

    // ---- images --------------------------------------------------------------------------

    @Test
    fun png_known_andRoutedToImageViewerOnceItExists() {
        val i = analyze("photo.png", Fixtures.png())
        assertEquals("png", i.detectedFormat.id)
        assertEquals(DetectionStatus.KNOWN, i.status)
        assertEquals(DetectionMethod.MAGIC_SIGNATURE, i.detectionMethod)
        assertEquals(ContentCategory.IMAGE, i.contentCategory)
        assertTrue(i.confidence >= 0.99)
        assertEquals(PreviewType.IMAGE, i.intendedPreview)
        assertEquals(PreviewType.FALLBACK_HEX, i.previewType)            // no image engine yet
        assertEquals(PreviewType.IMAGE, analyze("photo.png", Fixtures.png(), resolver = Fixtures.fullResolver).previewType)
    }

    @Test
    fun misleadingExtension_contentWins() {
        val i = analyze("photo.txt", Fixtures.png())
        assertEquals("png", i.detectedFormat.id)
        assertEquals(DetectionStatus.KNOWN, i.status)
        assertTrue(i.hasWarning("suggests"))
    }

    @Test
    fun pngNamedAsJpeg_isStillPng() {
        val i = analyze("photo.jpg", Fixtures.png())
        assertEquals("png", i.detectedFormat.id)
        assertTrue(i.hasWarning("suggests"))
    }

    @Test
    fun textNamedAsPng_isNotAPng() {
        val i = analyze("image.png", ascii("just some words in a text file"))
        assertEquals("unknown-text", i.detectedFormat.id)
        assertTrue(i.hasWarning("content is text"))
    }

    @Test
    fun otherImages() {
        assertEquals("jpeg", analyze("a.jpg", Fixtures.jpeg()).detectedFormat.id)
        assertEquals("gif", analyze("a.gif", Fixtures.gif()).detectedFormat.id)
        assertEquals("heic", analyze("a.heic", Fixtures.mp4("heic")).detectedFormat.id)
        assertEquals("avif", analyze("a.avif", Fixtures.mp4("avif")).detectedFormat.id)
        assertEquals("webp", analyze("a.webp", Fixtures.pad(ascii("RIFF") + b(0, 0, 0, 0) + ascii("WEBP"), 32)).detectedFormat.id)
    }

    @Test
    fun weakSignatureIsOnlyKnownWhenTheExtensionAgrees() {
        val withExt = analyze("a.bmp", Fixtures.bmp())
        assertEquals("bmp", withExt.detectedFormat.id)
        assertEquals(DetectionStatus.KNOWN, withExt.status)
        val without = analyze("blob", Fixtures.bmp())
        assertEquals("bmp", without.detectedFormat.id)
        assertEquals(DetectionStatus.PROBABLE, without.status)
        assertTrue(without.confidence < withExt.confidence)
    }

    @Test
    fun mp3FrameSync_isWeakEvidence() {
        assertEquals(DetectionStatus.KNOWN, analyze("a.mp3", Fixtures.mp3Frame()).status)
        assertEquals(DetectionStatus.PROBABLE, analyze("a", Fixtures.mp3Frame()).status)
        assertEquals("mp3", analyze("a", Fixtures.id3()).detectedFormat.id)
    }

    // ---- corrupted / truncated -----------------------------------------------------------

    @Test
    fun truncatedSignature_isCorrupted() {
        val i = analyze("a.png", b(0x89, 0x50, 0x4E, 0x47))
        assertEquals("png", i.detectedFormat.id)
        assertEquals(DetectionStatus.CORRUPTED, i.status)
        assertEquals(PreviewType.FALLBACK_HEX, analyze("a.png", b(0x89, 0x50, 0x4E, 0x47), resolver = Fixtures.fullResolver).previewType)
    }

    @Test
    fun pngWithDamagedHeader_isCorrupted() {
        val i = analyze("a.png", Fixtures.png().also { it[12] = 'X'.code.toByte() })
        assertEquals(DetectionStatus.CORRUPTED, i.status)
        assertTrue(i.warnings.isNotEmpty())
    }

    @Test
    fun truncatedGlb_isCorrupted() {
        assertEquals(DetectionStatus.CORRUPTED, analyze("m.glb", Fixtures.glb(size = 40, declared = 4000)).status)
        assertEquals(DetectionStatus.KNOWN, analyze("m.glb", Fixtures.glb()).status)
    }

    @Test
    fun tinyTextThatHappensToStartLikeASignature_isNotCalledCorrupted() {
        assertEquals("unknown-text", analyze("note", ascii("glTF")).detectedFormat.id)
        assertEquals("unknown-text", analyze("note", ascii("BM")).detectedFormat.id)
    }

    // ---- documents and containers --------------------------------------------------------

    @Test
    fun zipBasedDocuments_areToldApartByTheirContents() {
        assertEquals("docx", analyze("a.docx", Fixtures.docx()).detectedFormat.id)
        assertEquals("xlsx", analyze("a.xlsx", Fixtures.xlsx()).detectedFormat.id)
        assertEquals("pptx", analyze("a.pptx", Fixtures.pptx()).detectedFormat.id)
        assertEquals("odt", analyze("a.odt", Fixtures.odt()).detectedFormat.id)
        assertEquals("apk", analyze("a.apk", Fixtures.apk()).detectedFormat.id)
        assertEquals("jar", analyze("a.jar", Fixtures.jar()).detectedFormat.id)
        assertEquals("zip", analyze("a.zip", Fixtures.plainZip()).detectedFormat.id)
    }

    @Test
    fun docxRenamedToZip_isStillDocx_withAWarning() {
        val i = analyze("report.zip", Fixtures.docx())
        assertEquals("docx", i.detectedFormat.id)
        assertEquals(DetectionStatus.KNOWN, i.status)
        assertTrue(i.hasWarning("suggests"))
        assertEquals(PreviewType.OFFICE_DOCUMENT, i.intendedPreview)
    }

    @Test
    fun plainZipNamedDocx_isReportedAsZip() {
        val i = analyze("fake.docx", Fixtures.plainZip())
        assertEquals("zip", i.detectedFormat.id)
        assertTrue(i.hasWarning("suggests"))
    }

    @Test
    fun emptyZip_isRecognised() {
        assertEquals("zip", analyze("e.zip", Fixtures.emptyZip()).detectedFormat.id)
    }

    @Test
    fun truncatedZip_isCorrupted() {
        val z = Fixtures.docx()
        val i = analyze("a.docx", z.copyOf(z.size / 2))
        assertEquals(DetectionStatus.CORRUPTED, i.status)
    }

    @Test
    fun encryptedZip_isReported_andStillGetsTheArchiveViewer() {
        val i = analyze("secret.zip", Fixtures.markEncrypted(Fixtures.plainZip()), resolver = Fixtures.fullResolver)
        assertEquals(DetectionStatus.ENCRYPTED, i.status)
        assertEquals(PreviewType.ARCHIVE, i.previewType)
    }

    @Test
    fun encryptedPdf_isReported_andNotSentToThePdfViewer() {
        val i = analyze("a.pdf", Fixtures.pdf("/Encrypt 5 0 R "), resolver = Fixtures.fullResolver)
        assertEquals("pdf", i.detectedFormat.id)
        assertEquals(DetectionStatus.ENCRYPTED, i.status)
        assertEquals(PreviewType.FALLBACK_HEX, i.previewType)
        assertEquals(DetectionStatus.KNOWN, analyze("a.pdf", Fixtures.pdf()).status)
    }

    @Test
    fun ole2_usesHintsHonestly() {
        val byExt = analyze("a.doc", Fixtures.ole2())
        assertEquals("doc", byExt.detectedFormat.id)
        assertEquals(DetectionStatus.PROBABLE, byExt.status)
        val byMime = analyze("a", Fixtures.ole2(), mime = "application/vnd.ms-excel")
        assertEquals("xls", byMime.detectedFormat.id)
        val none = analyze("a", Fixtures.ole2())
        assertEquals("ole2", none.detectedFormat.id)
        assertEquals(DetectionStatus.AMBIGUOUS, none.status)
    }

    @Test
    fun rtfAndPdfAreRecognisedEvenThoughTheyLookLikeText() {
        assertEquals("rtf", analyze("a.rtf", ascii("{\\rtf1\\ansi Hello}")).detectedFormat.id)
        assertEquals("pdf", analyze("a", Fixtures.pdf()).detectedFormat.id)
    }

    // ---- audio / video / archives / executables / 3D -------------------------------------

    @Test
    fun media() {
        assertEquals("wav", analyze("a.wav", Fixtures.wav()).detectedFormat.id)
        assertEquals("flac", analyze("a.flac", Fixtures.flac()).detectedFormat.id)
        assertEquals("opus", analyze("a.ogg", Fixtures.ogg(opus = true)).detectedFormat.id)
        assertEquals("ogg", analyze("a.ogg", Fixtures.ogg(opus = false)).detectedFormat.id)
        assertEquals("mp4", analyze("a.mp4", Fixtures.mp4()).detectedFormat.id)
        assertEquals("m4a", analyze("a.m4a", Fixtures.mp4("M4A ")).detectedFormat.id)
        assertEquals("mkv", analyze("a.mkv", Fixtures.ebml("matroska")).detectedFormat.id)
        assertEquals("webm", analyze("a.webm", Fixtures.ebml("webm")).detectedFormat.id)
        assertFalse(analyze("a.mov", Fixtures.mp4("qt  ")).hasWarning("suggests"))
    }

    @Test
    fun tarUstarAndOldTar() {
        assertEquals(DetectionStatus.KNOWN, analyze("a.tar", Fixtures.tarBlock(ustar = true)).status)
        val v7 = analyze("a.tar", Fixtures.tarBlock(ustar = false))
        assertEquals("tar", v7.detectedFormat.id)
        assertEquals(DetectionMethod.BINARY_STRUCTURE, v7.detectionMethod)
        assertEquals("unknown-binary", analyze("a.tar", ByteArray(1024) { it.toByte() }).detectedFormat.id)
    }

    @Test
    fun executables() {
        assertEquals("elf", analyze("libx.so", Fixtures.elf()).detectedFormat.id)
        assertEquals("pe", analyze("a.exe", Fixtures.pe()).detectedFormat.id)
        assertEquals("class", analyze("A.class", Fixtures.javaClass()).detectedFormat.id)
        assertEquals("macho", analyze("a.out", Fixtures.machoFat()).detectedFormat.id)
        assertEquals("wasm", analyze("a.wasm", Fixtures.wasm()).detectedFormat.id)
        assertEquals("dex", analyze("classes.dex", Fixtures.dex()).detectedFormat.id)
        assertEquals(DetectionStatus.CORRUPTED, analyze("old.exe", Fixtures.dosStubOnly()).status)
    }

    @Test
    fun identifyOnlyFormats_areUnsupportedNotUnknown() {
        val sqlite = analyze("a.db", Fixtures.sqlite())
        assertEquals("sqlite", sqlite.detectedFormat.id)
        assertEquals(DetectionStatus.UNSUPPORTED, sqlite.status)
        assertEquals(PreviewType.FALLBACK_HEX, analyze("a.db", Fixtures.sqlite(), resolver = Fixtures.fullResolver).previewType)
        assertEquals(DetectionStatus.UNSUPPORTED, analyze("a.fbx", Fixtures.fbx()).status)
    }

    @Test
    fun threeD() {
        assertEquals("glb", analyze("a.glb", Fixtures.glb()).detectedFormat.id)
        assertEquals("ply", analyze("a.ply", ascii("ply\nformat ascii 1.0\nelement vertex 3\nend_header\n")).detectedFormat.id)
        val gltf = analyze("m.gltf", ascii("{\"asset\":{\"version\":\"2.0\"}}"))
        assertEquals("gltf", gltf.detectedFormat.id)
        assertEquals(DetectionStatus.KNOWN, gltf.status)
        val obj = ascii("v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n")
        assertEquals(DetectionStatus.KNOWN, analyze("m.obj", obj).status)
        assertEquals(DetectionStatus.PROBABLE, analyze("m", obj).status)
        assertEquals("obj", analyze("m", obj).detectedFormat.id)
    }

    @Test
    fun binaryStl_isRecognisedByItsExactSizeRelation() {
        val ok = analyze("cube.stl", Fixtures.stlBinary())
        assertEquals("stl", ok.detectedFormat.id)
        assertEquals(DetectionMethod.BINARY_STRUCTURE, ok.detectionMethod)
        assertEquals("unknown-binary", analyze("cube.stl", Fixtures.stlBinary(extra = 1)).detectedFormat.id)
        val ascii = analyze("cube.stl", ascii("solid cube\n facet normal 0 0 0\n  outer loop\n endloop\n endfacet\nendsolid cube\n"))
        assertEquals("stl", ascii.detectedFormat.id)
    }

    // ---- text ----------------------------------------------------------------------------

    @Test
    fun json_byExtensionAndByContent() {
        val json = ascii("{\"a\": 1}")
        assertEquals(DetectionStatus.KNOWN, analyze("a.json", json).status)
        val noExt = analyze("data", json)
        assertEquals("json", noExt.detectedFormat.id)
        assertEquals(DetectionStatus.PROBABLE, noExt.status)
        assertEquals("json", analyze("notes.txt", json).detectedFormat.id)
        assertFalse(analyze("notes.txt", json).hasWarning("suggests"))
    }

    @Test
    fun iniSectionHeaderIsNotJson() {
        val i = analyze("settings.ini", ascii("[section]\nkey=value\n"))
        assertEquals("ini", i.detectedFormat.id)
        assertEquals("unknown-text", analyze("settings", ascii("[tools]\nkey=value\n")).detectedFormat.id)
    }

    @Test
    fun jsonNamedFileThatIsProse_isFlagged() {
        val i = analyze("a.json", ascii("this is definitely not json"))
        assertEquals(DetectionStatus.CORRUPTED, i.status)
        assertEquals(PreviewType.FALLBACK_TEXT, i.previewType)
    }

    @Test
    fun xmlFamily() {
        assertEquals("svg", analyze("a.svg", ascii("<svg xmlns=\"http://www.w3.org/2000/svg\"/>")).detectedFormat.id)
        val refined = analyze("a.xml", ascii("<?xml version=\"1.0\"?><svg/>"))
        assertEquals("svg", refined.detectedFormat.id)
        assertFalse(refined.hasWarning("suggests"))
        assertEquals("xml", analyze("a.xml", ascii("<?xml version=\"1.0\"?><root/>")).detectedFormat.id)
        assertEquals("html", analyze("page", ascii("<!DOCTYPE html><html></html>")).detectedFormat.id)
    }

    @Test
    fun shebangAndFilenames() {
        assertEquals("sh", analyze("run", ascii("#!/bin/bash\necho hi\n")).detectedFormat.id)
        assertEquals("py", analyze("tool", ascii("#!/usr/bin/env python3\nprint(1)\n")).detectedFormat.id)
        assertEquals("dockerfile", analyze("Dockerfile", ascii("FROM alpine\n")).detectedFormat.id)
        assertEquals("makefile", analyze("Makefile", ascii("all:\n\techo hi\n")).detectedFormat.id)
        assertEquals("env", analyze(".env", ascii("KEY=value\n")).detectedFormat.id)
    }

    @Test
    fun codeAndTables() {
        val kt = analyze("Main.kt", ascii("fun main() {}\n"))
        assertEquals("kotlin", kt.detectedFormat.id)
        assertEquals(DetectionStatus.KNOWN, kt.status)
        val csv = analyze("t.csv", ascii("a,b\n1,2\n"))
        assertEquals("csv", csv.detectedFormat.id)
        assertEquals(PreviewType.TABLE, csv.intendedPreview)
        assertEquals(PreviewType.FALLBACK_TEXT, csv.previewType)
    }

    @Test
    fun declaredMimeCanIdentifyOtherwiseUnknownText() {
        val i = analyze("script", ascii("print('hi')\n"), mime = "text/x-python")
        assertEquals("py", i.detectedFormat.id)
        assertEquals(DetectionMethod.MIME_TYPE, i.detectionMethod)
        assertEquals(DetectionStatus.PROBABLE, i.status)
    }

    @Test
    fun unknownText_getsTheTextFallback() {
        val i = analyze("mystery", ascii("some text with no clues at all\n"))
        assertEquals("unknown-text", i.detectedFormat.id)
        assertEquals(DetectionStatus.UNKNOWN, i.status)
        assertEquals(PreviewType.FALLBACK_TEXT, i.previewType)
        assertEquals("US-ASCII", i.encoding!!.name)
    }

    @Test
    fun utf16Text_isDetectedWithAndWithoutBom() {
        val withBom = b(0xFF, 0xFE) + "hello wide text\n".toByteArray(Charsets.UTF_16LE)
        val i = analyze("a.txt", withBom)
        assertEquals("txt", i.detectedFormat.id)
        assertEquals("UTF-16LE", i.encoding!!.name)
        val noBom = analyze("a.txt", "hello wide text, no BOM here\n".toByteArray(Charsets.UTF_16BE))
        assertEquals("UTF-16BE", noBom.encoding!!.name)
    }

    // ---- binary and empty ----------------------------------------------------------------

    @Test
    fun genericBinaryExtensions_getTheHexViewer() {
        val data = ByteArray(256) { it.toByte() }
        for (name in listOf("a.bin", "a.dat", "a.raw", "a.mnt")) {
            val i = analyze(name, data)
            assertEquals(name, "binary", i.detectedFormat.id)
            assertEquals(DetectionStatus.UNKNOWN, i.status)
            assertEquals(PreviewType.HEX, i.intendedPreview)
        }
    }

    @Test
    fun unknownBinary_alwaysGetsAFallback() {
        val i = analyze("blob", ByteArray(256) { it.toByte() })
        assertEquals("unknown-binary", i.detectedFormat.id)
        assertEquals(DetectionStatus.UNKNOWN, i.status)
        assertEquals(PreviewType.FALLBACK_HEX, i.previewType)
        assertTrue(i.confidence < 0.5)
    }

    @Test
    fun binFileThatIsReallyAnElf_isIdentified() {
        val i = analyze("firmware.bin", Fixtures.elf())
        assertEquals("elf", i.detectedFormat.id)
        assertFalse(i.hasWarning("suggests"))
    }

    @Test
    fun emptyFile() {
        val i = analyze("a.txt", ByteArray(0))
        assertEquals("empty", i.detectedFormat.id)
        assertEquals(ContentCategory.EMPTY, i.contentCategory)
        assertEquals(DetectionStatus.KNOWN, i.status)
        assertEquals(PreviewType.FALLBACK_TEXT, i.previewType)
        assertEquals(0L, i.fileSize)
    }

    // ---- declared MIME as supporting evidence only ---------------------------------------

    @Test
    fun conflictingMime_isWarnedAbout_butNeverWins() {
        val i = analyze("a.png", Fixtures.png(), mime = "image/jpeg")
        assertEquals("png", i.detectedFormat.id)
        assertTrue(i.hasWarning("declares"))
        assertFalse(analyze("a.png", Fixtures.png(), mime = "application/octet-stream").hasWarning("declares"))
        assertFalse(analyze("a.png", Fixtures.png(), mime = "image/png").hasWarning("declares"))
    }
}
