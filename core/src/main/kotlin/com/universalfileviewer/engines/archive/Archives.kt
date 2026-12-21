package com.universalfileviewer.engines.archive

import com.universalfileviewer.core.common.hasAscii
import com.universalfileviewer.core.common.u16le
import com.universalfileviewer.core.common.u32le
import com.universalfileviewer.core.fileaccess.SafeByteReader
import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * One archive member. [dataOffset] is where the member's bytes start for TAR (0 for ZIP, which
 * needs the local header to be read first, see [ZipArchive.readEntry]).
 */
class ArchiveEntry(
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val compressedSize: Long,
    val method: String,
    val encrypted: Boolean,
    val modified: String?,
    internal val headerOffset: Long,
)

class ArchiveListing(
    val entries: List<ArchiveEntry>,
    /** Not every entry could be listed (limits reached). */
    val truncated: Boolean,
    /** Structural problem found, if any. The entries read before it are still returned. */
    val problem: String?,
    val unsupportedReason: String? = null,
) {
    val totalSize: Long get() = entries.sumOf { it.size }
    val totalCompressed: Long get() = entries.sumOf { it.compressedSize }
    val encryptedCount: Int get() = entries.count { it.encrypted }
}

/** Entry content read for preview, always bounded. */
class EntryData(val bytes: ByteArray, val truncated: Boolean)

class ArchiveException(message: String) : Exception(message)

/** Names come from untrusted archives. Used for display only: nothing is ever extracted to disk. */
internal fun cleanEntryName(raw: String): String =
    raw.replace('\\', '/').filter { !Character.isISOControl(it) }.trimStart('/')

object ZipArchive {
    const val MAX_ENTRIES = 100_000
    private const val MAX_DIRECTORY_BYTES = 8 * 1024 * 1024
    private const val EOCD_SEARCH = 65_557

    fun list(reader: SafeByteReader): ArchiveListing {
        val size = reader.size
        if (size < 22) return ArchiveListing(emptyList(), false, "File too small to be a ZIP archive")
        val tail = reader.readLastBytes(minOf(size, EOCD_SEARCH.toLong()).toInt())
        var eocd = -1
        for (i in tail.size - 22 downTo 0) if (tail.hasAscii("PK\u0005\u0006", i)) { eocd = i; break }
        if (eocd < 0) return ArchiveListing(emptyList(), false, "ZIP end-of-central-directory record not found (truncated or damaged)")

        val total = tail.u16le(eocd + 10)
        val cdSize = tail.u32le(eocd + 12)
        val cdOffset = tail.u32le(eocd + 16)
        if (total == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
            return ArchiveListing(emptyList(), false, null, "ZIP64 archives are not supported for listing yet")
        }
        val eocdAbs = size - tail.size + eocd
        if (cdOffset + cdSize > eocdAbs) return ArchiveListing(emptyList(), false, "Central directory lies outside the file (truncated or damaged)")
        if (cdSize > MAX_DIRECTORY_BYTES || cdSize > reader.limits.maxSingleReadBytes) {
            return ArchiveListing(emptyList(), false, null, "The central directory is too large to list safely (${cdSize} bytes)")
        }

        val dir = reader.readRange(cdOffset, cdSize.toInt())
        val out = ArrayList<ArchiveEntry>()
        var p = 0
        var problem: String? = null
        var truncated = false
        while (p + 46 <= dir.size) {
            if (out.size >= MAX_ENTRIES) { truncated = true; break }
            if (!dir.hasAscii("PK\u0001\u0002", p)) { problem = "Invalid central directory entry"; break }
            val flags = dir.u16le(p + 8)
            val method = dir.u16le(p + 10)
            val time = dir.u16le(p + 12)
            val date = dir.u16le(p + 14)
            val csize = dir.u32le(p + 20)
            val usize = dir.u32le(p + 24)
            val nameLen = dir.u16le(p + 28)
            val extraLen = dir.u16le(p + 30)
            val commentLen = dir.u16le(p + 32)
            val localOffset = dir.u32le(p + 42)
            val end = p + 46 + nameLen + extraLen + commentLen
            if (end > dir.size) { problem = "A directory entry runs past the end of the directory"; break }
            val utf8 = (flags and 0x800) != 0
            val name = cleanEntryName(String(dir, p + 46, nameLen, if (utf8) Charsets.UTF_8 else Charsets.ISO_8859_1))
            out += ArchiveEntry(
                path = name, isDirectory = name.endsWith("/"), size = usize, compressedSize = csize,
                method = methodName(method), encrypted = (flags and 1) != 0, modified = dosDate(date, time), headerOffset = localOffset,
            )
            p = end
        }
        return ArchiveListing(out, truncated, problem)
    }

    /**
     * Reads at most [maxBytes] of an entry's decompressed content. Only stored and deflated entries
     * are supported; encrypted entries are refused. Output is capped, so a ZIP bomb cannot expand.
     */
    fun readEntry(reader: SafeByteReader, entry: ArchiveEntry, maxBytes: Int): EntryData {
        if (entry.encrypted) throw ArchiveException("This entry is encrypted")
        if (entry.isDirectory) throw ArchiveException("This entry is a folder")
        val h = reader.readRange(entry.headerOffset, 30)
        if (h.size < 30 || !h.hasAscii("PK\u0003\u0004", 0)) throw ArchiveException("Invalid local header")
        val dataStart = entry.headerOffset + 30 + h.u16le(26) + h.u16le(28)
        return when (entry.method) {
            "stored" -> {
                val n = minOf(entry.size, maxBytes.toLong()).toInt()
                EntryData(reader.readRange(dataStart, n), entry.size > maxBytes)
            }
            "deflate" -> inflate(reader, dataStart, entry.compressedSize, maxBytes)
            else -> throw ArchiveException("Compression method '${entry.method}' cannot be previewed")
        }
    }

    private fun inflate(reader: SafeByteReader, start: Long, compressed: Long, maxBytes: Int): EntryData {
        val inflater = Inflater(true)
        try {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var pos = start
            val end = minOf(start + compressed, reader.size)
            var truncated = false
            while (!inflater.finished()) {
                if (inflater.needsInput()) {
                    if (pos >= end) break
                    val chunk = reader.readRange(pos, minOf(16 * 1024L, end - pos).toInt())
                    if (chunk.isEmpty()) break
                    inflater.setInput(chunk); pos += chunk.size
                }
                val n = try { inflater.inflate(buf) } catch (e: DataFormatException) { throw ArchiveException("Corrupt compressed data: ${e.message}") }
                val room = maxBytes - out.size()
                if (n > room) { out.write(buf, 0, room); truncated = true; break }
                out.write(buf, 0, n)
                if (n == 0 && inflater.needsDictionary()) throw ArchiveException("Unsupported compressed data")
            }
            return EntryData(out.toByteArray(), truncated)
        } finally {
            inflater.end()
        }
    }

    private fun methodName(m: Int) = when (m) {
        0 -> "stored"; 8 -> "deflate"; 9 -> "deflate64"; 12 -> "bzip2"; 14 -> "lzma"; 93 -> "zstd"; 95 -> "xz"; 98 -> "ppmd"; 99 -> "aes"
        else -> "method $m"
    }

    internal fun dosDate(date: Int, time: Int): String? {
        val year = (date shr 9) + 1980
        val month = (date shr 5) and 15
        val day = date and 31
        if (month !in 1..12 || day !in 1..31) return null
        return String.format("%04d-%02d-%02d %02d:%02d", year, month, day, (time shr 11) and 31, (time shr 5) and 63)
    }
}

object TarArchive {
    private const val BLOCK = 512
    private const val MAX_NAME = 4096

    fun list(reader: SafeByteReader): ArchiveListing {
        val size = reader.size
        val out = ArrayList<ArchiveEntry>()
        var pos = 0L
        var longName: String? = null
        var zeroBlocks = 0
        while (pos + BLOCK <= size) {
            if (out.size >= ZipArchive.MAX_ENTRIES) return ArchiveListing(out, true, null)
            val h = reader.readRange(pos, BLOCK)
            if (h.size < BLOCK) break
            if (h.all { it.toInt() == 0 }) { if (++zeroBlocks >= 2) break; pos += BLOCK; continue }
            zeroBlocks = 0
            val entrySize = parseOctal(h, 124, 12)
                ?: return ArchiveListing(out, false, "Invalid size field in TAR header at offset $pos")
            val type = h[156].toInt().toChar()
            var name = str(h, 0, 100)
            if (h.hasAscii("ustar", 257)) { val prefix = str(h, 345, 155); if (prefix.isNotEmpty()) name = "$prefix/$name" }
            val dataStart = pos + BLOCK
            val padded = (entrySize + BLOCK - 1) / BLOCK * BLOCK
            if (type == 'L') { // GNU long name: data holds the next entry's name
                if (entrySize in 1..MAX_NAME) longName = str(reader.readRange(dataStart, entrySize.toInt()), 0, entrySize.toInt())
            } else if (type != 'x' && type != 'g') { // PAX headers are skipped
                val finalName = cleanEntryName(longName ?: name)
                longName = null
                val isDir = type == '5' || finalName.endsWith("/")
                val mtime = parseOctal(h, 136, 12)
                out += ArchiveEntry(
                    path = if (isDir && !finalName.endsWith("/")) "$finalName/" else finalName,
                    isDirectory = isDir, size = if (isDir) 0 else entrySize, compressedSize = if (isDir) 0 else entrySize,
                    method = "stored", encrypted = false,
                    modified = mtime?.let { java.time.Instant.ofEpochSecond(it).toString().replace('T', ' ').substring(0, 16) },
                    headerOffset = dataStart,
                )
            }
            pos = dataStart + padded
        }
        val problem = if (pos > size && out.isNotEmpty()) "The archive ends inside the last entry (truncated)" else null
        return ArchiveListing(out, false, problem)
    }

    fun readEntry(reader: SafeByteReader, entry: ArchiveEntry, maxBytes: Int): EntryData {
        if (entry.isDirectory) throw ArchiveException("This entry is a folder")
        val n = minOf(entry.size, maxBytes.toLong(), maxOf(0L, reader.size - entry.headerOffset)).toInt()
        return EntryData(reader.readRange(entry.headerOffset, n), entry.size > maxBytes)
    }

    private fun str(b: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && end < b.size && b[end].toInt() != 0) end++
        return String(b, off, end - off, Charsets.UTF_8)
    }

    private fun parseOctal(b: ByteArray, off: Int, len: Int): Long? {
        if ((b[off].toInt() and 0x80) != 0) { // GNU base-256 for very large values
            var v = (b[off].toInt() and 0x7F).toLong()
            for (i in 1 until len) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
            return v.takeIf { it >= 0 }
        }
        val s = str(b, off, len).trim()
        if (s.isEmpty()) return 0
        return s.toLongOrNull(8)
    }
}

/** Folder-style view over a flat entry list. Synthesises folders that archives omit. */
object ArchiveTree {
    class Node(val name: String, val isDirectory: Boolean, val entry: ArchiveEntry?, val childCount: Int)

    /** Direct children of [prefix] ("" for root, otherwise ending with "/"), folders first, then by name. */
    fun children(entries: List<ArchiveEntry>, prefix: String): List<Node> {
        val dirs = HashMap<String, Int>()
        val files = ArrayList<Node>()
        for (e in entries) {
            if (!e.path.startsWith(prefix) || e.path.length == prefix.length) continue
            val rest = e.path.substring(prefix.length)
            val slash = rest.indexOf('/')
            if (slash < 0) files += Node(rest, false, e, 0)
            else dirs.merge(rest.substring(0, slash), if (slash == rest.length - 1) 0 else 1) { a, b -> a + b }
        }
        val folders = dirs.map { (n, c) -> Node(n, true, null, c) }
        return folders.sortedBy { it.name.lowercase() } + files.sortedBy { it.name.lowercase() }
    }
}
