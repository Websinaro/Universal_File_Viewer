package com.universalfileviewer.engines.archive

import com.universalfileviewer.core.fileaccess.InMemoryByteSource
import com.universalfileviewer.core.fileaccess.SafeByteReader
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ArchivesTest {
    private fun reader(bytes: ByteArray) = SafeByteReader(InMemoryByteSource(bytes))

    private fun zip(vararg items: Pair<String, ByteArray>, stored: Boolean = false): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((name, data) in items) {
                val e = ZipEntry(name)
                if (stored) { e.method = ZipEntry.STORED; e.size = data.size.toLong(); e.compressedSize = data.size.toLong(); e.crc = java.util.zip.CRC32().also { it.update(data) }.value }
                z.putNextEntry(e); z.write(data); z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    @Test fun listsZipEntriesAndFolders() {
        val r = reader(zip("a.txt" to "hello".toByteArray(), "dir/" to ByteArray(0), "dir/b.txt" to "world!".toByteArray()))
        val l = ZipArchive.list(r)
        assertNull(l.problem)
        assertEquals(listOf("a.txt", "dir/", "dir/b.txt"), l.entries.map { it.path })
        assertTrue(l.entries[1].isDirectory)
        assertEquals(6L, l.entries[2].size)
        assertEquals("deflate", l.entries[0].method)
    }

    @Test fun readsDeflatedAndStoredEntries() {
        val text = "hello hello hello hello".toByteArray()
        for (stored in listOf(false, true)) {
            val r = reader(zip("a.txt" to text, stored = stored))
            val e = ZipArchive.list(r).entries.single()
            assertEquals(String(text), String(ZipArchive.readEntry(r, e, 1000).bytes))
        }
    }

    @Test fun previewOutputIsCappedSoBombsCannotExpand() {
        val big = ByteArray(5_000_000) // compresses to a few KB
        val r = reader(zip("zeros.bin" to big))
        val e = ZipArchive.list(r).entries.single()
        val data = ZipArchive.readEntry(r, e, 1024)
        assertEquals(1024, data.bytes.size)
        assertTrue(data.truncated)
    }

    @Test fun truncatedZipReportsProblem() {
        val z = zip("a.txt" to "hello".toByteArray())
        val l = ZipArchive.list(reader(z.copyOf(z.size - 10)))
        assertNotNull(l.problem)
        assertTrue(l.entries.isEmpty())
    }

    @Test fun rejectsNonZip() {
        assertNotNull(ZipArchive.list(reader(ByteArray(100) { 7 })).problem)
    }

    @Test fun listsAndReadsTar() {
        val tar = ByteArrayOutputStream()
        fun header(name: String, size: Int, type: Char): ByteArray {
            val h = ByteArray(512)
            name.toByteArray().copyInto(h)
            String.format("%011o", size).toByteArray().copyInto(h, 124)
            h[156] = type.code.toByte()
            "ustar".toByteArray().copyInto(h, 257)
            return h
        }
        tar.write(header("docs/", 0, '5'))
        tar.write(header("docs/r.txt", 5, '0')); tar.write("hello".toByteArray()); tar.write(ByteArray(507))
        tar.write(ByteArray(1024))
        val r = reader(tar.toByteArray())
        val l = TarArchive.list(r)
        assertNull(l.problem)
        assertEquals(listOf("docs/", "docs/r.txt"), l.entries.map { it.path })
        assertEquals("hello", String(TarArchive.readEntry(r, l.entries[1], 100).bytes))
    }

    @Test fun encryptedEntriesAreRefused() {
        val e = ArchiveEntry("x", false, 1, 1, "deflate", true, null, 0)
        try { ZipArchive.readEntry(reader(ByteArray(64)), e, 10); fail() } catch (ex: ArchiveException) { assertTrue(ex.message!!.contains("encrypted")) }
    }

    @Test fun treeSynthesisesMissingFolders() {
        val l = ZipArchive.list(reader(zip("top.txt" to ByteArray(1), "a/b/c.txt" to ByteArray(1), "a/d.txt" to ByteArray(1))))
        val root = ArchiveTree.children(l.entries, "")
        assertEquals(listOf("a", "top.txt"), root.map { it.name })
        assertTrue(root[0].isDirectory)
        assertEquals(listOf("b", "d.txt"), ArchiveTree.children(l.entries, "a/").map { it.name })
        assertFalse(ArchiveTree.children(l.entries, "a/b/").single().isDirectory)
    }

    @Test fun namesAreSanitised() {
        assertEquals("etc/passwd", cleanEntryName("/etc/passwd"))
        assertEquals("a/b", cleanEntryName("a\\b"))
    }
}
