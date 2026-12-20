package com.universalfileviewer.engines.text

import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import com.universalfileviewer.core.fileaccess.UnknownSizeException
import com.universalfileviewer.core.search.ByteSearcher
import com.universalfileviewer.core.search.SearchLimits
import com.universalfileviewer.core.search.SearchResult
import java.io.ByteArrayOutputStream

/**
 * @property number zero-based line number
 * @property startOffset byte offset of the first byte of the line
 * @property truncated the line was longer than [TextDocument.MAX_LINE_BYTES] and was cut for display
 */
class TextLine(val number: Long, val startOffset: Long, val text: String, val truncated: Boolean)

/** Zero-based line and column (in UTF-16 code units of the decoded line). */
data class LineColumn(val line: Long, val column: Int, val approximate: Boolean = false)

/**
 * Read-only, windowed access to a text file of any size.
 *
 * Lines are located through a sparse index (one checkpoint every [checkpointInterval] lines) that
 * is built incrementally by [indexMore], so opening is instant and memory stays tiny even for
 * multi-gigabyte logs. Only the requested lines are ever decoded; extremely long lines are cut
 * at [MAX_LINE_BYTES]. A line ends at LF; a CR before it is dropped. Lone CR line endings
 * (classic Mac OS) are not treated as line breaks.
 */
class TextDocument(
    private val reader: SafeByteReader,
    val layout: TextLayout = TextLayout.UTF8,
    private val checkpointInterval: Int = 1024,
) {
    init {
        require(checkpointInterval > 0) { "checkpointInterval must be positive" }
        if (reader.size == UNKNOWN_SIZE) throw UnknownSizeException()
    }

    private val size = reader.size
    private val checkpoints = ArrayList<Long>().apply { add(layout.bomLength.toLong()) }
    private var scannedUntil = layout.bomLength.toLong()
    private var newlines = 0L
    private var lastLineStart = layout.bomLength.toLong()

    val sizeBytes: Long get() = size

    @get:Synchronized
    val isFullyIndexed: Boolean get() = scannedUntil >= size

    /** Exact once [isFullyIndexed]; otherwise a lower bound. */
    @get:Synchronized
    val lineCount: Long
        get() = if (size <= layout.bomLength) 0 else newlines + (if (lastLineStart < size) 1 else 0)

    /** Scans up to [maxBytes] more bytes for line breaks. Returns true when the whole file is indexed. */
    @Synchronized
    fun indexMore(maxBytes: Long = DEFAULT_INDEX_STEP): Boolean {
        require(maxBytes > 0) { "maxBytes must be positive" }
        var budget = maxBytes
        while (scannedUntil < size && budget > 0) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("indexing cancelled")
            var want = minOf(CHUNK.toLong(), size - scannedUntil, budget).toInt()
            if (scannedUntil + want < size) want -= want % layout.unit   // keep chunks aligned to code units
            if (want <= 0) break
            val chunk = reader.readRange(scannedUntil, want)
            if (chunk.isEmpty()) break
            var i = layout.nextNewline(chunk, 0)
            while (i < chunk.size) {
                newlines++
                val after = scannedUntil + i + layout.unit
                lastLineStart = after
                if (newlines % checkpointInterval == 0L) checkpoints.add(after)
                i = layout.nextNewline(chunk, i + layout.unit)
            }
            scannedUntil += chunk.size
            budget -= chunk.size
        }
        return scannedUntil >= size
    }

    /**
     * Returns up to [count] lines starting at line [first]. Indexes further into the file first if
     * needed (bounded by [maxIndexBytes]); if the line is still not reachable the result is shorter.
     */
    fun readLines(first: Long, count: Int, maxIndexBytes: Long = DEFAULT_INDEX_STEP): List<TextLine> {
        require(first >= 0) { "first cannot be negative" }
        require(count in 0..MAX_LINES_PER_READ) { "count must be between 0 and $MAX_LINES_PER_READ" }
        if (count == 0 || size <= layout.bomLength) return emptyList()

        synchronized(this) {
            var budget = maxIndexBytes
            while (!isFullyIndexed && newlines < first + count && budget > 0) {
                val step = minOf(budget, DEFAULT_INDEX_STEP)
                indexMore(step)
                budget -= step
            }
        }
        val (startOffset, startLine) = synchronized(this) {
            // A line beyond the indexed region of a not-yet-indexed file cannot be located cheaply.
            if (!isFullyIndexed && newlines < first) return emptyList()
            val k = minOf(first / checkpointInterval, (checkpoints.size - 1).toLong()).toInt()
            Pair(checkpoints[k], k.toLong() * checkpointInterval)
        }

        val out = ArrayList<TextLine>(minOf(count, 256))
        val buf = ByteArrayOutputStream()
        val cap = MAX_LINE_BYTES - MAX_LINE_BYTES % layout.unit
        var lineNo = startLine
        var lineStart = startOffset
        var lineBytes = 0L
        var pos = startOffset
        var done = false

        fun emit() {
            if (lineNo >= first) out += makeLine(lineNo, lineStart, buf.toByteArray(), lineBytes > cap)
        }

        while (!done && pos < size) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("read cancelled")
            val chunk = reader.readRange(pos, minOf(CHUNK.toLong(), size - pos).toInt())
            if (chunk.isEmpty()) break
            var i = 0
            while (i < chunk.size) {
                val nl = layout.nextNewline(chunk, i)
                if (nl > i && lineNo >= first) {
                    val room = cap - buf.size()
                    if (room > 0) buf.write(chunk, i, minOf(room, nl - i))
                }
                lineBytes += (nl - i)
                if (nl >= chunk.size) { i = chunk.size; break }
                emit()
                if (lineNo >= first && out.size >= count) { done = true; break }
                lineNo++
                buf.reset()
                lineBytes = 0
                lineStart = pos + nl + layout.unit
                i = nl + layout.unit
            }
            pos += chunk.size
        }
        if (!done && lineStart < size && out.size < count) emit()
        return out
    }

    private fun makeLine(number: Long, start: Long, bytes: ByteArray, truncated: Boolean): TextLine {
        var text = String(bytes, layout.charset)
        if (text.endsWith("\r")) text = text.dropLast(1)
        return TextLine(number, start, text, truncated)
    }

    /** Byte offset of the start of [line], or null if the line does not exist (yet). */
    fun lineStartOffset(line: Long): Long? = readLines(line, 1).firstOrNull()?.startOffset

    /** Converts a byte offset to a line/column (indexing as far as needed). */
    fun offsetToLineColumn(offset: Long): LineColumn {
        require(offset >= 0) { "offset cannot be negative" }
        val target = (minOf(offset, size) - layout.bomLength).let { it - it % layout.unit }.coerceAtLeast(0) + layout.bomLength
        synchronized(this) {
            while (!isFullyIndexed && scannedUntil <= target) indexMore(DEFAULT_INDEX_STEP)
        }
        val (k, checkpointOffset) = synchronized(this) {
            var lo = 0
            var hi = checkpoints.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) ushr 1
                if (checkpoints[mid] <= target) lo = mid else hi = mid - 1
            }
            Pair(lo, checkpoints[lo])
        }
        var line = k.toLong() * checkpointInterval
        var pos = checkpointOffset
        var lineStart = pos
        while (pos < target) {
            val chunk = reader.readRange(pos, minOf(CHUNK.toLong(), target - pos).toInt())
            if (chunk.isEmpty()) break
            var i = layout.nextNewline(chunk, 0)
            while (i < chunk.size) {
                line++
                lineStart = pos + i + layout.unit
                i = layout.nextNewline(chunk, i + layout.unit)
            }
            pos += chunk.size
        }
        val length = target - lineStart
        if (length > APPROX_COLUMN_LIMIT) return LineColumn(line, (length / layout.unit).toInt(), approximate = true)
        val text = String(reader.readRange(lineStart, length.toInt()), layout.charset)
        return LineColumn(line, text.length)
    }

    /** Converts a line/column back to a byte offset, or null if the line does not exist. */
    fun lineColumnToOffset(line: Long, column: Int): Long? {
        require(column >= 0) { "column cannot be negative" }
        val l = readLines(line, 1).firstOrNull() ?: return null
        val prefix = l.text.substring(0, minOf(column, l.text.length))
        return l.startOffset + prefix.toByteArray(layout.charset).size
    }

    /**
     * Searches the raw bytes for [query] (encoded in the file's encoding). Case-insensitivity is
     * ASCII-only. Returns byte offsets; use [offsetToLineColumn] to navigate to a match.
     */
    fun find(
        query: String,
        fromOffset: Long,
        forward: Boolean = true,
        ignoreCase: Boolean = false,
        limits: SearchLimits = SearchLimits(),
    ): SearchResult {
        require(query.isNotEmpty()) { "The search text is empty" }
        val pattern = query.toByteArray(layout.charset)
        return ByteSearcher.find(
            reader, pattern, maxOf(fromOffset, layout.bomLength.toLong()), forward, ignoreCase,
            layout.unit, layout.bomLength.toLong(), limits,
        )
    }

    companion object {
        const val MAX_LINE_BYTES = 16 * 1024
        const val MAX_LINES_PER_READ = 1000
        const val DEFAULT_INDEX_STEP = 64L * 1024 * 1024
        private const val CHUNK = 256 * 1024
        private const val APPROX_COLUMN_LIMIT = 1L shl 20
    }
}
