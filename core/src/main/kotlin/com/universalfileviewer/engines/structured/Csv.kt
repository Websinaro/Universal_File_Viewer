package com.universalfileviewer.engines.structured

import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import com.universalfileviewer.core.fileaccess.UnknownSizeException
import com.universalfileviewer.engines.text.TextLayout

/** Splits one CSV record (which may contain quoted line breaks) into fields. Lenient on malformed quoting. */
object CsvRecordParser {
    fun split(record: String, delimiter: Char): List<String> {
        val fields = ArrayList<String>()
        val cur = StringBuilder()
        var state = FIELD_START
        for (c in record) {
            when (state) {
                FIELD_START -> when (c) {
                    '"' -> state = QUOTED
                    delimiter -> { fields += ""; }
                    else -> { cur.append(c); state = UNQUOTED }
                }
                UNQUOTED -> if (c == delimiter) { fields += cur.toString(); cur.setLength(0); state = FIELD_START } else cur.append(c)
                QUOTED -> if (c == '"') state = QUOTE_IN_QUOTED else cur.append(c)
                QUOTE_IN_QUOTED -> when (c) {
                    '"' -> { cur.append('"'); state = QUOTED }
                    delimiter -> { fields += cur.toString(); cur.setLength(0); state = FIELD_START }
                    else -> { cur.append(c); state = UNQUOTED }
                }
            }
        }
        fields += cur.toString()
        return fields
    }

    private const val FIELD_START = 0
    private const val UNQUOTED = 1
    private const val QUOTED = 2
    private const val QUOTE_IN_QUOTED = 3
}

object CsvDialect {
    /** Picks the delimiter among `, ; TAB |` whose per-record field count is the most consistent. */
    fun detect(sample: String, candidates: String = ",;\t|"): Char {
        val lines = sample.lineSequence().filter { it.isNotBlank() }.take(20).toList()
        if (lines.size < 2) return ','
        var best = ','
        var bestScore = -1
        for (d in candidates) {
            val counts = lines.map { CsvRecordParser.split(it, d).size }
            val modal = counts.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: continue
            val score = if (modal.key > 1) modal.value * 100 + modal.key else 0
            if (score > bestScore) { bestScore = score; best = d }
        }
        return if (bestScore <= 0) ',' else best
    }
}

class CsvPage(
    val firstRecord: Long,
    val rows: List<List<String>>,
    val reachedEnd: Boolean,
    /** At least one record or cell was cut to stay within display limits. */
    val truncated: Boolean,
)

/**
 * Paged, read-only CSV/TSV access for files of any size (ASCII-compatible encodings only; UTF-16/32
 * files should use the text viewer). A sparse index of record start offsets is built incrementally
 * with a quote-aware scanner, so quoted line breaks never split a record.
 */
class CsvTable(
    private val reader: SafeByteReader,
    val layout: TextLayout,
    val delimiter: Char,
    private val checkpointInterval: Int = 512,
) {
    init {
        require(layout.unit == 1) { "CSV paging supports ASCII-compatible encodings only" }
        require(delimiter.code < 128 && delimiter != '"' && delimiter != '\n' && delimiter != '\r') { "Invalid delimiter" }
        if (reader.size == UNKNOWN_SIZE) throw UnknownSizeException()
    }

    private val size = reader.size
    private val checkpoints = ArrayList<Long>().apply { add(layout.bomLength.toLong()) }
    private var scannedUntil = layout.bomLength.toLong()
    private var records = 0L
    private var lastStart = layout.bomLength.toLong()
    private var scanState = FIELD_START

    @get:Synchronized
    val isFullyIndexed: Boolean get() = scannedUntil >= size

    /** Exact once [isFullyIndexed]; otherwise a lower bound. */
    @get:Synchronized
    val recordCount: Long get() = if (size <= layout.bomLength) 0 else records + (if (lastStart < size) 1 else 0)

    @Synchronized
    fun indexMore(maxBytes: Long = 64L * 1024 * 1024): Boolean {
        var budget = maxBytes
        while (scannedUntil < size && budget > 0) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("indexing cancelled")
            val chunk = reader.readRange(scannedUntil, minOf(CHUNK.toLong(), size - scannedUntil, budget).toInt())
            if (chunk.isEmpty()) break
            for (idx in chunk.indices) {
                if (advance(chunk[idx].toInt())) {
                    records++
                    lastStart = scannedUntil + idx + 1
                    if (records % checkpointInterval == 0L) checkpoints.add(lastStart)
                }
            }
            scannedUntil += chunk.size
            budget -= chunk.size
        }
        return scannedUntil >= size
    }

    /** Feeds one byte to the scanner; true if it ended a record. */
    private fun advance(b: Int): Boolean {
        val d = delimiter.code
        when (scanState) {
            FIELD_START -> when (b) { '"'.code -> scanState = QUOTED; d -> {}; '\n'.code -> return true; else -> scanState = UNQUOTED }
            UNQUOTED -> when (b) { d -> scanState = FIELD_START; '\n'.code -> { scanState = FIELD_START; return true } }
            QUOTED -> if (b == '"'.code) scanState = QUOTE_IN_QUOTED
            QUOTE_IN_QUOTED -> when (b) {
                '"'.code -> scanState = QUOTED
                d -> scanState = FIELD_START
                '\n'.code -> { scanState = FIELD_START; return true }
                else -> scanState = UNQUOTED
            }
        }
        return false
    }

    /** Reads up to [count] records starting at record [first] (zero-based, header included). */
    fun readRecords(first: Long, count: Int): CsvPage {
        require(first >= 0) { "first cannot be negative" }
        require(count in 0..MAX_RECORDS_PER_READ) { "count must be between 0 and $MAX_RECORDS_PER_READ" }
        if (count == 0 || size <= layout.bomLength) return CsvPage(first, emptyList(), size <= layout.bomLength, false)

        val (startOffset, startRecord) = synchronized(this) {
            var budget = 256L * 1024 * 1024
            while (!isFullyIndexed && records < first + count && budget > 0) { indexMore(64L * 1024 * 1024); budget -= 64L * 1024 * 1024 }
            if (!isFullyIndexed && records < first) return CsvPage(first, emptyList(), false, false)
            val k = minOf(first / checkpointInterval, (checkpoints.size - 1).toLong()).toInt()
            Pair(checkpoints[k], k.toLong() * checkpointInterval)
        }

        val rows = ArrayList<List<String>>(minOf(count, 256))
        val buf = java.io.ByteArrayOutputStream()
        var truncated = false
        var recordNo = startRecord
        var recordBytes = 0L
        var st = FIELD_START
        var pos = startOffset
        var hasContent = false
        val d = delimiter.code

        fun emit() {
            if (recordNo >= first) {
                var text = String(buf.toByteArray(), layout.charset)
                if (text.endsWith("\r")) text = text.dropLast(1)
                val fields = CsvRecordParser.split(text, delimiter).map {
                    if (it.length > MAX_CELL_CHARS) { truncated = true; it.take(MAX_CELL_CHARS) } else it
                }
                rows += fields
            }
        }

        while (pos < size && rows.size < count) {
            val chunk = reader.readRange(pos, minOf(CHUNK.toLong(), size - pos).toInt())
            if (chunk.isEmpty()) break
            var idx = 0
            while (idx < chunk.size && rows.size < count) {
                val b = chunk[idx].toInt()
                var ended = false
                when (st) {
                    FIELD_START -> when (b) { '"'.code -> st = QUOTED; d -> {}; '\n'.code -> ended = true; else -> st = UNQUOTED }
                    UNQUOTED -> when (b) { d -> st = FIELD_START; '\n'.code -> { st = FIELD_START; ended = true } }
                    QUOTED -> if (b == '"'.code) st = QUOTE_IN_QUOTED
                    QUOTE_IN_QUOTED -> when (b) {
                        '"'.code -> st = QUOTED
                        d -> st = FIELD_START
                        '\n'.code -> { st = FIELD_START; ended = true }
                        else -> st = UNQUOTED
                    }
                }
                if (ended) {
                    emit()
                    recordNo++
                    buf.reset(); recordBytes = 0; hasContent = false
                } else {
                    hasContent = true
                    if (recordNo >= first) {
                        if (recordBytes < MAX_RECORD_BYTES) buf.write(b) else truncated = true
                    }
                    recordBytes++
                }
                idx++
            }
            pos += idx
        }
        val atEnd = pos >= size
        if (atEnd && hasContent && rows.size < count) { emit(); }
        return CsvPage(first, rows, atEnd, truncated)
    }

    /** Number of columns, judged from the first [sample] records (the widest wins). */
    fun columnCount(sample: Int = 200): Int = readRecords(0, minOf(sample, MAX_RECORDS_PER_READ)).rows.maxOfOrNull { it.size } ?: 0

    /** Heuristic: a header is a first row of unique, non-empty, non-numeric cells above rows that contain numbers. */
    fun guessHasHeader(): Boolean {
        val rows = readRecords(0, 21).rows
        if (rows.size < 2) return false
        val first = rows[0]
        if (first.any { it.isBlank() || it.toDoubleOrNull() != null } || first.toSet().size != first.size) return false
        return rows.drop(1).any { r -> r.any { it.toDoubleOrNull() != null } }
    }

    companion object {
        const val MAX_RECORDS_PER_READ = 1000
        const val MAX_CELL_CHARS = 2000
        const val MAX_RECORD_BYTES = 256 * 1024
        private const val CHUNK = 256 * 1024
        private const val FIELD_START = 0
        private const val UNQUOTED = 1
        private const val QUOTED = 2
        private const val QUOTE_IN_QUOTED = 3
    }
}

/** Partial YAML support: an outline of the keys, found by indentation. It does not parse YAML. */
object YamlOutline {
    class Entry(val line: Int, val depth: Int, val key: String)

    private val keyPattern = Regex("^(\\s*)(?:-\\s+)?(\"[^\"]*\"|'[^']*'|[^\\s#:\\-][^:#]*?)\\s*:(?:\\s|$)")

    fun extract(lines: List<String>, maxEntries: Int = 2000): List<Entry> {
        val out = ArrayList<Entry>()
        val indents = ArrayList<Int>()
        for ((n, raw) in lines.withIndex()) {
            if (out.size >= maxEntries) break
            if (raw.isBlank() || raw.trimStart().startsWith("#") || raw.startsWith("---") || raw.startsWith("...")) {
                if (raw.startsWith("---")) indents.clear()
                continue
            }
            val m = keyPattern.find(raw) ?: continue
            val indent = m.groupValues[1].length + if (raw.trimStart().startsWith("- ")) 2 else 0
            while (indents.isNotEmpty() && indents.last() >= indent) indents.removeAt(indents.size - 1)
            out += Entry(n, indents.size, m.groupValues[2].trim().trim('"', '\''))
            indents.add(indent)
        }
        return out
    }
}
