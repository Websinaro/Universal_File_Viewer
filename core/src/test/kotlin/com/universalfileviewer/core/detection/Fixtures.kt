package com.universalfileviewer.core.detection

import com.universalfileviewer.core.fileaccess.InMemoryByteSource
import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.metadata.FileMetadataExtractor
import com.universalfileviewer.core.metadata.RawFileInfo
import com.universalfileviewer.core.previewresolver.PreviewResolver
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Small synthetic files that satisfy each format's header checks. */
object Fixtures {
    fun b(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }
    fun ascii(s: String): ByteArray = s.toByteArray(Charsets.ISO_8859_1)
    fun pad(a: ByteArray, size: Int): ByteArray = a.copyOf(maxOf(size, a.size))
    private fun u32le(v: Long) = b((v and 0xFF).toInt(), ((v shr 8) and 0xFF).toInt(), ((v shr 16) and 0xFF).toInt(), ((v shr 24) and 0xFF).toInt())

    fun png(): ByteArray = b(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) +
        b(0, 0, 0, 13) + ascii("IHDR") + b(0, 0, 0, 1, 0, 0, 0, 1, 8, 6, 0, 0, 0) + b(0, 0, 0, 0) +
        b(0, 0, 0, 0) + ascii("IEND") + b(0xAE, 0x42, 0x60, 0x82)

    fun jpeg(): ByteArray = b(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10) + ascii("JFIF") + b(0, 1, 1, 0, 0, 1, 0, 1, 0, 0, 0xFF, 0xD9)
    fun gif(): ByteArray = ascii("GIF89a") + b(1, 0, 1, 0, 0x80, 0, 0) + b(0x3B)
    fun pdf(extra: String = ""): ByteArray = ascii("%PDF-1.7\n1 0 obj\n<<>>\nendobj\ntrailer\n<< /Root 1 0 R $extra>>\n%%EOF\n")

    fun elf(): ByteArray = pad(b(0x7F, 0x45, 0x4C, 0x46, 2, 1, 1, 0), 64).also { it[18] = 0x3E }

    fun glb(size: Int = 40, declared: Long = size.toLong(), version: Long = 2): ByteArray {
        val a = ByteArray(size)
        ascii("glTF").copyInto(a)
        u32le(version).copyInto(a, 4)
        u32le(declared).copyInto(a, 8)
        return a
    }

    fun pe(): ByteArray = ByteArray(128).also {
        it[0] = 'M'.code.toByte(); it[1] = 'Z'.code.toByte(); it[0x3C] = 0x40
        ascii("PE").copyInto(it, 0x40)
    }

    fun dosStubOnly(): ByteArray = ByteArray(64).also {
        it[0] = 'M'.code.toByte(); it[1] = 'Z'.code.toByte(); it[0x3C] = 0x80.toByte()
    }

    fun javaClass(): ByteArray = pad(b(0xCA, 0xFE, 0xBA, 0xBE, 0, 0, 0, 52), 32)
    fun machoFat(): ByteArray = pad(b(0xCA, 0xFE, 0xBA, 0xBE, 0, 0, 0, 2), 64)
    fun wasm(): ByteArray = b(0x00, 0x61, 0x73, 0x6D, 1, 0, 0, 0)
    fun dex(): ByteArray = pad(ascii("dex\n035\u0000"), 112)
    fun sqlite(): ByteArray = ByteArray(100).also { ascii("SQLite format 3\u0000").copyInto(it); it[16] = 0x10 }
    fun fbx(): ByteArray = pad(ascii("Kaydara FBX Binary  \u0000") + b(0x1A, 0x00, 0xE8, 0x1C, 0, 0), 64)
    fun wav(): ByteArray = pad(ascii("RIFF") + b(36, 0, 0, 0) + ascii("WAVEfmt "), 44)
    fun mp4(brand: String = "isom"): ByteArray = b(0, 0, 0, 0x18) + ascii("ftyp") + ascii(brand) + b(0, 0, 2, 0) + ascii("isomiso2")
    fun id3(): ByteArray = pad(ascii("ID3") + b(4, 0, 0, 0, 0, 0, 0), 32)
    fun mp3Frame(): ByteArray = pad(b(0xFF, 0xFB, 0x90, 0x64), 64)
    fun bmp(): ByteArray = ByteArray(54).also { ascii("BM").copyInto(it); it[14] = 40 }
    fun flac(): ByteArray = pad(ascii("fLaC") + b(0, 0, 0, 34), 64)
    fun ogg(opus: Boolean): ByteArray = ByteArray(64).also {
        ascii("OggS").copyInto(it)
        if (opus) ascii("OpusHead").copyInto(it, 28)
    }
    fun ebml(doc: String): ByteArray = pad(b(0x1A, 0x45, 0xDF, 0xA3, 0x93, 0x42, 0x82, 0x88) + ascii(doc), 64)
    fun ole2(): ByteArray = ByteArray(512).also {
        b(0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1).copyInto(it)
        it[28] = 0xFE.toByte(); it[29] = 0xFF.toByte()
    }

    fun tarBlock(ustar: Boolean): ByteArray {
        val t = ByteArray(1024)
        ascii("a.txt").copyInto(t)
        ascii("0000644").copyInto(t, 100)
        ascii("00000000000").copyInto(t, 124)
        if (ustar) ascii("ustar").copyInto(t, 257)
        for (i in 148..155) t[i] = 0x20
        val sum = (0 until 512).sumOf { t[it].toInt() and 0xFF }
        ascii(String.format("%06o", sum)).copyInto(t, 148)
        t[154] = 0; t[155] = 0x20
        return t
    }

    fun stlBinary(triangles: Int = 2, extra: Int = 0): ByteArray {
        val a = ByteArray(84 + 50 * triangles + extra)
        u32le(triangles.toLong()).copyInto(a, 80)
        return a
    }

    fun zip(entries: List<Pair<String, ByteArray>>, storedFirst: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            entries.forEachIndexed { index, (name, data) ->
                val e = ZipEntry(name)
                if (storedFirst && index == 0) {
                    val crc = CRC32().also { it.update(data) }
                    e.method = ZipEntry.STORED
                    e.size = data.size.toLong(); e.compressedSize = data.size.toLong(); e.crc = crc.value
                }
                z.putNextEntry(e)
                z.write(data)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    fun emptyZip(): ByteArray = ascii("PK\u0005\u0006") + ByteArray(18)

    fun docx() = zip(listOf("[Content_Types].xml" to ascii("<Types/>"), "word/document.xml" to ascii("<w:document/>")))
    fun xlsx() = zip(listOf("[Content_Types].xml" to ascii("<Types/>"), "xl/workbook.xml" to ascii("<workbook/>")))
    fun pptx() = zip(listOf("[Content_Types].xml" to ascii("<Types/>"), "ppt/presentation.xml" to ascii("<p/>")))
    fun odt() = zip(listOf("mimetype" to ascii("application/vnd.oasis.opendocument.text"), "content.xml" to ascii("<office/>")), storedFirst = true)
    fun apk() = zip(listOf("AndroidManifest.xml" to ByteArray(8), "classes.dex" to dex()))
    fun jar() = zip(listOf("META-INF/MANIFEST.MF" to ascii("Manifest-Version: 1.0\n"), "A.class" to javaClass()))
    fun plainZip() = zip(listOf("a.txt" to ascii("hello"), "dir/" to ByteArray(0)))

    /** Sets the "encrypted" flag on every entry, as a ZIP with traditional encryption would. */
    fun markEncrypted(zip: ByteArray): ByteArray {
        val a = zip.copyOf()
        for (i in 0 until a.size - 10) {
            if (a[i] == 'P'.code.toByte() && a[i + 1] == 'K'.code.toByte()) {
                val local = a[i + 2].toInt() == 3 && a[i + 3].toInt() == 4
                val central = a[i + 2].toInt() == 1 && a[i + 3].toInt() == 2
                if (local) a[i + 6] = (a[i + 6].toInt() or 1).toByte()
                if (central) a[i + 8] = (a[i + 8].toInt() or 1).toByte()
            }
        }
        return a
    }

    fun analyze(
        name: String,
        bytes: ByteArray,
        mime: String? = null,
        resolver: PreviewResolver = PreviewResolver(PreviewResolver.FALLBACKS_ONLY),
    ): DetectedFileInfo {
        val md = FileMetadataExtractor.extract(RawFileInfo("content://t/$name", name, bytes.size.toLong(), mime))
        SafeByteReader(InMemoryByteSource(bytes)).use { return UniversalFileAnalyzer(resolver).analyzeBlocking(md, it) }
    }

    val fullResolver = PreviewResolver(PreviewType.values().toSet())
}
