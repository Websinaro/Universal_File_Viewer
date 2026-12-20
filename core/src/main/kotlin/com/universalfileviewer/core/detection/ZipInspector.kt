package com.universalfileviewer.core.detection

import com.universalfileviewer.core.common.u16le
import com.universalfileviewer.core.common.u32le
import com.universalfileviewer.core.common.hasAscii
import com.universalfileviewer.core.fileaccess.SafeByteReader

/**
 * What a ZIP container looks like from its central directory.
 *
 * @property listingComplete [entryNames] holds every entry (otherwise refinement must not rely on it)
 * @property problem set if the container structure is damaged or truncated
 */
class ZipPeek(
    val entryNames: List<String>,
    val entryCount: Int,
    val encryptedEntryCount: Int,
    val fileEntryCount: Int,
    val mimetypeEntry: String?,
    val listingComplete: Boolean,
    val zip64: Boolean,
    val problem: String?,
) {
    val allFilesEncrypted: Boolean get() = fileEntryCount > 0 && encryptedEntryCount >= fileEntryCount
}

/**
 * Reads only the end-of-central-directory record and the central directory, never any file
 * data, and refuses unreasonably large directories. Safe against ZIP bombs because nothing
 * is ever decompressed.
 */
object ZipInspector {
    private const val EOCD_SEARCH = 65_557          // 22 byte record + 64 KiB comment
    private const val MAX_DIRECTORY_BYTES = 4 * 1024 * 1024
    private const val MAX_ENTRIES = 100_000
    private const val MAX_NAME_BYTES = 4096

    fun peek(reader: SafeByteReader): ZipPeek? {
        val size = reader.size
        if (size < 22) return null

        val tail = reader.readLastBytes(minOf(size, EOCD_SEARCH.toLong()).toInt())
        val eocd = findEndRecord(tail) ?: return ZipPeek(
            emptyList(), 0, 0, 0, null, false, false,
            "The ZIP end-of-central-directory record was not found (truncated or damaged archive)",
        )
        val total = tail.u16le(eocd + 10)
        val cdSize = tail.u32le(eocd + 12)
        val cdOffset = tail.u32le(eocd + 16)
        val mimetype = readMimetype(reader)

        if (total == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
            return ZipPeek(emptyList(), total, 0, 0, mimetype, false, true, null)
        }
        val eocdAbsolute = size - tail.size + eocd
        if (cdOffset + cdSize > eocdAbsolute) {
            return ZipPeek(emptyList(), total, 0, 0, mimetype, false, false,
                "The ZIP central directory lies outside the file (truncated or damaged archive)")
        }
        if (cdSize > MAX_DIRECTORY_BYTES || cdSize > reader.limits.maxSingleReadBytes) {
            return ZipPeek(emptyList(), total, 0, 0, mimetype, false, false, null)
        }

        val dir = reader.readRange(cdOffset, cdSize.toInt())
        val names = ArrayList<String>()
        var count = 0
        var encrypted = 0
        var files = 0
        var p = 0
        var problem: String? = null
        while (p + 46 <= dir.size && count < MAX_ENTRIES) {
            if (!dir.hasAscii("PK\u0001\u0002", p)) {
                problem = "The ZIP central directory contains an invalid entry"
                break
            }
            val flags = dir.u16le(p + 8)
            val nameLen = dir.u16le(p + 28)
            val extraLen = dir.u16le(p + 30)
            val commentLen = dir.u16le(p + 32)
            val end = p + 46 + nameLen + extraLen + commentLen
            if (end > dir.size) {
                problem = "A ZIP central directory entry runs past the end of the directory"
                break
            }
            val name = String(dir, p + 46, minOf(nameLen, MAX_NAME_BYTES), Charsets.UTF_8)
            names += name
            if (!name.endsWith("/")) {
                files++
                if ((flags and 1) != 0) encrypted++
            }
            count++
            p = end
        }
        val complete = problem == null && count == total
        return ZipPeek(names, count, encrypted, files, mimetype, complete, false, problem)
    }

    private fun findEndRecord(tail: ByteArray): Int? {
        var i = tail.size - 22
        while (i >= 0) {
            if (tail.hasAscii("PK\u0005\u0006", i)) {
                val commentLen = tail.u16le(i + 20)
                if (i + 22 + commentLen <= tail.size) return i
            }
            i--
        }
        return null
    }

    /** OpenDocument files store their MIME type as the first, uncompressed entry named "mimetype". */
    private fun readMimetype(reader: SafeByteReader): String? {
        val head = reader.readFirstBytes(minOf(reader.size, 1024L).toInt())
        if (head.size < 30 || !head.hasAscii("PK\u0003\u0004", 0)) return null
        val method = head.u16le(8)
        val compressed = head.u32le(18)
        val nameLen = head.u16le(26)
        val extraLen = head.u16le(28)
        if (!head.hasAscii("mimetype", 30) || nameLen != 8 || method != 0) return null
        val start = 30 + nameLen + extraLen
        if (compressed !in 1..200 || start + compressed > head.size) return null
        return String(head, start, compressed.toInt(), Charsets.US_ASCII)
    }
}
