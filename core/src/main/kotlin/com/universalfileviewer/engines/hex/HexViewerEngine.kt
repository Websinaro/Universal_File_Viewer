package com.universalfileviewer.engines.hex

import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import com.universalfileviewer.core.fileaccess.UnknownSizeException
import com.universalfileviewer.core.search.ByteSearcher
import com.universalfileviewer.core.search.SearchLimits
import com.universalfileviewer.core.search.SearchResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout

/** One row of a hex dump. */
class HexRow(val offset: Long, val bytes: ByteArray) {
    /** Upper-case hex, space separated, padded so that short last rows stay aligned. */
    fun hexText(bytesPerRow: Int): String {
        val sb = StringBuilder(bytesPerRow * 3)
        for (i in 0 until bytesPerRow) {
            if (i > 0) sb.append(' ')
            if (i < bytes.size) {
                val v = bytes[i].toInt() and 0xFF
                sb.append(HEX[v shr 4]).append(HEX[v and 0xF])
            } else sb.append("  ")
        }
        return sb.toString()
    }

    /** Printable ASCII as is, everything else as '.'. */
    fun asciiText(): String = String(CharArray(bytes.size) { i ->
        val v = bytes[i].toInt() and 0xFF
        if (v in 0x20..0x7E) v.toChar() else '.'
    })

    private companion object {
        const val HEX = "0123456789ABCDEF"
    }
}

/**
 * Read-only hex inspection over a [SafeByteReader]: paged rows, jump to offset, hex/ASCII search.
 * Only the requested rows are ever read, so multi-gigabyte files are fine.
 */
class HexViewerEngine(
    private val reader: SafeByteReader,
    val bytesPerRow: Int = 16,
) {
    init {
        require(bytesPerRow in MIN_BYTES_PER_ROW..MAX_BYTES_PER_ROW) {
            "bytesPerRow must be between $MIN_BYTES_PER_ROW and $MAX_BYTES_PER_ROW"
        }
    }

    val size: Long
        get() = reader.size.also { if (it == UNKNOWN_SIZE) throw UnknownSizeException() }

    val rowCount: Long get() = (size + bytesPerRow - 1) / bytesPerRow

    /** Number of hex digits to show for offsets (at least 8). */
    val offsetWidth: Int get() = maxOf(8, java.lang.Long.toHexString(maxOf(size, 1L)).length)

    fun formatOffset(offset: Long): String = java.lang.Long.toHexString(offset).uppercase().padStart(offsetWidth, '0')

    fun readRows(firstRow: Long, rowCount: Int): List<HexRow> {
        require(firstRow >= 0) { "firstRow cannot be negative" }
        require(rowCount in 0..MAX_ROWS_PER_READ) { "rowCount must be between 0 and $MAX_ROWS_PER_READ" }
        if (rowCount == 0 || firstRow >= this.rowCount) return emptyList()
        val offset = firstRow * bytesPerRow
        val data = reader.readRange(offset, rowCount * bytesPerRow)
        val rows = ArrayList<HexRow>((data.size + bytesPerRow - 1) / bytesPerRow)
        var i = 0
        while (i < data.size) {
            val n = minOf(bytesPerRow, data.size - i)
            rows += HexRow(offset + i, data.copyOfRange(i, i + n))
            i += n
        }
        return rows
    }

    /** Row that contains [offset] (jump-to-offset). The offset must lie inside the file. */
    fun rowOf(offset: Long): Long {
        require(offset in 0 until maxOf(size, 1L)) { "Offset $offset is outside the file (size $size)" }
        return offset / bytesPerRow
    }

    fun columnOf(offset: Long): Int = (offset % bytesPerRow).toInt()

    fun findBytes(pattern: ByteArray, from: Long, forward: Boolean = true, limits: SearchLimits = SearchLimits()): SearchResult =
        ByteSearcher.find(reader, pattern, from, forward, limits = limits)

    /** Searches for ASCII/Latin-1 text. Characters above U+00FF cannot be searched as single bytes. */
    fun findAscii(text: String, from: Long, forward: Boolean = true, ignoreCase: Boolean = false, limits: SearchLimits = SearchLimits()): SearchResult {
        require(text.isNotEmpty()) { "The search text is empty" }
        require(text.all { it.code < 256 }) { "Only ASCII/Latin-1 text can be searched as bytes" }
        return ByteSearcher.find(reader, text.toByteArray(Charsets.ISO_8859_1), from, forward, foldAscii = ignoreCase, limits = limits)
    }

    suspend fun findBytesAsync(
        pattern: ByteArray, from: Long, forward: Boolean = true, limits: SearchLimits = SearchLimits(),
        timeoutMillis: Long = reader.limits.defaultTimeoutMillis, dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): SearchResult = withTimeout(timeoutMillis) { runInterruptible(dispatcher) { findBytes(pattern, from, forward, limits) } }

    companion object {
        const val MIN_BYTES_PER_ROW = 4
        const val MAX_BYTES_PER_ROW = 64
        const val MAX_ROWS_PER_READ = 4096

        /**
         * Parses "DE AD BE EF", "0xDE,0xAD", "de:ad:be:ef" or "deadbeef" into bytes.
         * Returns null if the text is not an even number of hex digits.
         */
        fun parseHexPattern(text: String): ByteArray? {
            val tokens = text.trim().split(Regex("[\\s,:\\-]+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return null
            val digits = StringBuilder()
            for (t in tokens) digits.append(if (t.startsWith("0x") || t.startsWith("0X")) t.substring(2) else t)
            if (digits.isEmpty() || digits.length % 2 != 0 || digits.length / 2 > ByteSearcher.MAX_PATTERN_BYTES) return null
            val out = ByteArray(digits.length / 2)
            for (i in out.indices) {
                val hi = Character.digit(digits[2 * i], 16)
                val lo = Character.digit(digits[2 * i + 1], 16)
                if (hi < 0 || lo < 0) return null
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return out
        }
    }
}
