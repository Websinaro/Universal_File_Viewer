package com.universalfileviewer.core.metadata

import com.universalfileviewer.core.common.MAX_DISPLAY_NAME_LENGTH
import com.universalfileviewer.core.common.UNNAMED_FILE
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import java.io.File
import java.io.FileNotFoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileMetadataExtractorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun meta(name: String?, size: Long = 10, mime: String? = null, dir: Boolean = false) =
        FileMetadataExtractor.extract(RawFileInfo("content://x/1", name, size, mime, isDirectory = dir))

    @Test
    fun normalFilename() {
        val m = meta("Report.PDF")
        assertEquals("Report.PDF", m.displayName)
        assertEquals("Report", m.baseName)
        assertEquals("pdf", m.extension)
        assertEquals(listOf("pdf"), m.extensions)
        assertFalse(m.isHidden)
        assertEquals(EntryKind.FILE, m.kind)
        assertEquals(10L, m.sizeBytes)
        assertTrue(m.warnings.isEmpty())
    }

    @Test
    fun hiddenFile_leadingDotIsNotAnExtension() {
        val m = meta(".bashrc")
        assertTrue(m.isHidden)
        assertEquals("", m.extension)
        assertTrue(m.extensions.isEmpty())
        assertEquals(".bashrc", m.baseName)
    }

    @Test
    fun hiddenFileWithExtension() {
        val m = meta(".config.json")
        assertTrue(m.isHidden)
        assertEquals("json", m.extension)
        assertEquals(".config", m.baseName)
    }

    @Test
    fun multipleExtensions() {
        val m = meta("Backup.Tar.GZ")
        assertEquals("gz", m.extension)
        assertEquals(listOf("tar", "gz"), m.extensions)
        assertEquals("Backup.Tar", m.baseName)
    }

    @Test
    fun noExtension() {
        for (name in listOf("README", "Dockerfile", "Makefile")) {
            val m = meta(name)
            assertEquals(name, "", m.extension)
            assertEquals(name, m.baseName)
            assertFalse(m.isHidden)
        }
    }

    @Test
    fun trailingDot_meansNoExtension() {
        val m = meta("file.")
        assertEquals("", m.extension)
        assertEquals("file.", m.baseName)
    }

    @Test
    fun emptyFileOnDisk() {
        val f = tmp.newFile("empty.txt")
        val m = FileMetadataExtractor.extract(f)
        assertEquals(0L, m.sizeBytes)
        assertTrue(m.isSizeKnown)
        assertEquals("txt", m.extension)
        assertEquals(EntryKind.FILE, m.kind)
    }

    @Test
    fun directoryOnDisk() {
        val d = tmp.newFolder("photos.2024")
        val m = FileMetadataExtractor.extract(d)
        assertTrue(m.isDirectory)
        assertEquals(0L, m.sizeBytes)
        assertEquals("", m.extension)
        assertEquals("photos.2024", m.baseName)
    }

    @Test
    fun directoryFromProvider_ignoresReportedSize() {
        val m = meta("folder", size = 4096, dir = true)
        assertTrue(m.isDirectory)
        assertEquals(0L, m.sizeBytes)
    }

    @Test
    fun missingFile_throws() {
        assertThrows(FileNotFoundException::class.java) { FileMetadataExtractor.extract(File(tmp.root, "nope")) }
    }

    @Test
    fun fileOnDisk_reportsSizeAndTimestamp() {
        val f = tmp.newFile("a.bin").also { it.writeBytes(ByteArray(123)) }
        val m = FileMetadataExtractor.extract(f)
        assertEquals(123L, m.sizeBytes)
        assertEquals(f.lastModified(), m.lastModifiedMillis)
    }

    @Test
    fun unknownOrNegativeSize_becomesUnknown() {
        assertEquals(UNKNOWN_SIZE, meta("a.bin", size = -1).sizeBytes)
        assertEquals(UNKNOWN_SIZE, meta("a.bin", size = -42).sizeBytes)
        assertFalse(meta("a.bin", size = -1).isSizeKnown)
    }

    @Test
    fun declaredMime_isNormalised_andNeverTrustedBlindly() {
        assertEquals("text/plain", meta("a", mime = "Text/Plain; charset=UTF-8").declaredMimeType)
        assertNull(meta("a", mime = "garbage").declaredMimeType)
        assertNull(meta("a", mime = "  ").declaredMimeType)
        assertNull(meta("a", mime = null).declaredMimeType)
    }

    @Test
    fun nonPositiveTimestamp_becomesNull() {
        val raw = RawFileInfo("u", "a", lastModifiedMillis = 0)
        assertNull(FileMetadataExtractor.extract(raw).lastModifiedMillis)
    }

    @Test
    fun missingName_becomesUnnamed_withWarning() {
        val m = meta(null)
        assertEquals(UNNAMED_FILE, m.displayName)
        assertTrue(m.warnings.isNotEmpty())
    }

    @Test
    fun pathComponents_areStripped() {
        val m = meta("../../etc/passwd.txt")
        assertEquals("passwd.txt", m.displayName)
        assertEquals("txt", m.extension)
        assertTrue(m.warnings.isNotEmpty())
    }

    @Test
    fun dotNames_becomeUnnamed() {
        assertEquals(UNNAMED_FILE, meta("..").displayName)
        assertEquals(UNNAMED_FILE, meta(".").displayName)
        assertEquals(UNNAMED_FILE, meta("   ").displayName)
        assertEquals(UNNAMED_FILE, meta("folder/").displayName)
    }

    @Test
    fun bidiOverrideAndControlCharacters_areRemoved() {
        // Without sanitising, the RLO would render this as "photoexe.png"-looking text.
        val m = meta("photo\u202Egnp.exe\u0000\n")
        assertEquals("photognp.exe", m.displayName)
        assertEquals("exe", m.extension)
        assertTrue(m.warnings.isNotEmpty())
    }

    @Test
    fun veryLongNames_areCapped_withoutSplittingSurrogatePairs() {
        val name = "😀".repeat(MAX_DISPLAY_NAME_LENGTH + 50) + ".txt"
        val m = meta(name)
        assertEquals(MAX_DISPLAY_NAME_LENGTH, m.displayName.codePointCount(0, m.displayName.length))
        assertFalse(Character.isLowSurrogate(m.displayName.first()))
        assertTrue(m.warnings.isNotEmpty())
    }

    @Test
    fun providerWarnings_arePreserved() {
        val m = FileMetadataExtractor.extract(RawFileInfo("u", "a.txt", warnings = listOf("w1")))
        assertTrue(m.warnings.contains("w1"))
    }

    @Test
    fun extensionLowercasing_doesNotDependOnTheDefaultLocale() {
        val original = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale("tr", "TR")) // "I".lowercase() is dotless in Turkish
            assertEquals("tif", meta("scan.TIF").extension)
        } finally {
            java.util.Locale.setDefault(original)
        }
    }
}
