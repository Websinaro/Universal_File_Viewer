package com.universalfileviewer.core.search

import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import com.universalfileviewer.core.fileaccess.UnknownSizeException

/** Bounds for one search call, so a search over a multi-gigabyte file can never run away. */
class SearchLimits(
    /** Stop after scanning this many bytes and report [SearchResult.LimitReached]. */
    val maxBytesScanned: Long = 256L * 1024 * 1024,
    val chunkSize: Int = 256 * 1024,
) {
    init {
        require(maxBytesScanned > 0) { "maxBytesScanned must be positive" }
        require(chunkSize >= 4096) { "chunkSize must be at least 4096" }
    }
}

sealed interface SearchResult {
    data class Found(val offset: Long, val length: Int) : SearchResult
    data object NotFound : SearchResult

    /**
     * The scan budget ran out. Forward search: call again with `from = resumeOffset`.
     * Backward search: call again with `from = resumeOffset`.
     */
    data class LimitReached(val resumeOffset: Long) : SearchResult
}

/** Chunked, bounded, optionally ASCII-case-insensitive byte pattern search. */
object ByteSearcher {
    const val MAX_PATTERN_BYTES = 256

    /**
     * @param from forward: first offset a match may start at; backward: last offset a match may start at
     * @param foldAscii compare A-Z and a-z as equal (ASCII only)
     * @param alignment matches must start at offsets that are a multiple of this (2/4 for UTF-16/32)
     * @param origin offset that [alignment] is relative to (e.g. the BOM length)
     */
    fun find(
        reader: SafeByteReader,
        pattern: ByteArray,
        from: Long,
        forward: Boolean = true,
        foldAscii: Boolean = false,
        alignment: Int = 1,
        origin: Long = 0,
        limits: SearchLimits = SearchLimits(),
    ): SearchResult {
        require(pattern.isNotEmpty()) { "The search pattern is empty" }
        require(pattern.size <= MAX_PATTERN_BYTES) { "The search pattern is longer than $MAX_PATTERN_BYTES bytes" }
        require(from >= 0) { "from cannot be negative" }
        require(alignment >= 1) { "alignment must be at least 1" }
        val size = reader.size
        if (size == UNKNOWN_SIZE) throw UnknownSizeException()

        val chunk = minOf(limits.chunkSize, reader.limits.maxSingleReadBytes)
        require(chunk > pattern.size) { "The read limit is too small for this pattern" }
        val needle = if (foldAscii) ByteArray(pattern.size) { fold(pattern[it]) } else pattern
        return if (forward) findForward(reader, needle, from, size, foldAscii, alignment, origin, chunk, limits)
        else findBackward(reader, needle, from, size, foldAscii, alignment, origin, chunk, limits)
    }

    private fun findForward(
        reader: SafeByteReader, pattern: ByteArray, from: Long, size: Long, fold: Boolean,
        alignment: Int, origin: Long, chunk: Int, limits: SearchLimits,
    ): SearchResult {
        var pos = from
        var scanned = 0L
        val overlap = pattern.size - 1
        while (pos < size) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("search cancelled")
            if (scanned >= limits.maxBytesScanned) return SearchResult.LimitReached(pos)
            val data = reader.readRange(pos, chunk)
            val idx = indexOf(data, pattern, pos, fold, alignment, origin)
            if (idx >= 0) return SearchResult.Found(pos + idx, pattern.size)
            if (pos + data.size >= size) return SearchResult.NotFound
            val advance = data.size - overlap
            pos += advance
            scanned += advance
        }
        return SearchResult.NotFound
    }

    private fun findBackward(
        reader: SafeByteReader, pattern: ByteArray, from: Long, size: Long, fold: Boolean,
        alignment: Int, origin: Long, chunk: Int, limits: SearchLimits,
    ): SearchResult {
        val overlap = pattern.size - 1
        var end = minOf(size, from + pattern.size)           // exclusive end of the region still to scan
        var firstPass = true
        var scanned = 0L
        while (end > 0) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("search cancelled")
            if (scanned >= limits.maxBytesScanned) return SearchResult.LimitReached(end)
            val start = maxOf(0L, end - chunk)
            val data = reader.readRange(start, (end - start).toInt())
            val maxStart = if (firstPass) minOf(from - start, (data.size - pattern.size).toLong()).toInt() else data.size - pattern.size
            val idx = lastIndexOf(data, pattern, maxStart, start, fold, alignment, origin)
            if (idx >= 0) return SearchResult.Found(start + idx, pattern.size)
            if (start == 0L) return SearchResult.NotFound
            scanned += (end - start) - overlap
            end = start + overlap
            firstPass = false
        }
        return SearchResult.NotFound
    }

    private fun isAligned(absolute: Long, alignment: Int, origin: Long) = alignment == 1 || (absolute - origin) % alignment == 0L

    private fun indexOf(data: ByteArray, p: ByteArray, base: Long, fold: Boolean, alignment: Int, origin: Long): Int {
        val last = data.size - p.size
        var i = 0
        while (i <= last) {
            if (isAligned(base + i, alignment, origin) && matchesAt(data, i, p, fold)) return i
            i++
        }
        return -1
    }

    private fun lastIndexOf(data: ByteArray, p: ByteArray, maxStart: Int, base: Long, fold: Boolean, alignment: Int, origin: Long): Int {
        var i = minOf(maxStart, data.size - p.size)
        while (i >= 0) {
            if (isAligned(base + i, alignment, origin) && matchesAt(data, i, p, fold)) return i
            i--
        }
        return -1
    }

    private fun matchesAt(data: ByteArray, at: Int, p: ByteArray, fold: Boolean): Boolean {
        if (!fold) {
            if (data[at] != p[0]) return false
            for (k in 1 until p.size) if (data[at + k] != p[k]) return false
            return true
        }
        for (k in p.indices) if (fold(data[at + k]) != p[k]) return false
        return true
    }

    private fun fold(b: Byte): Byte = if (b in 0x41..0x5A) (b + 0x20).toByte() else b
}
