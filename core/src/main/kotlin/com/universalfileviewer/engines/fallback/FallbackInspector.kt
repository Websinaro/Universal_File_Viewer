package com.universalfileviewer.engines.fallback

import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import kotlin.math.ln

class ExtractedString(val offset: Long, val text: String, val utf16: Boolean)

class ByteFrequency(val value: Int, val count: Long)

/**
 * A useful overview of any file the app cannot parse. Everything is computed from a bounded
 * sample, so it is safe for multi-gigabyte files; [sampledBytes] says how much was looked at.
 */
class FallbackReport(
    val fileSize: Long,
    val sampledBytes: Int,
    /** Shannon entropy in bits per byte (0..8): near 8 suggests compressed or encrypted data. */
    val entropy: Double,
    val printableRatio: Double,
    val nulRatio: Double,
    val topBytes: List<ByteFrequency>,
    val strings: List<ExtractedString>,
    /** The first bytes as hex, for a quick look at the header. */
    val headHex: String,
    val verdict: String,
)

object FallbackInspector {
    const val DEFAULT_SAMPLE_BYTES = 1024 * 1024
    private const val MIN_STRING = 5
    private const val MAX_STRINGS = 200
    private const val MAX_STRING_CHARS = 200

    fun inspect(reader: SafeByteReader, sampleBytes: Int = DEFAULT_SAMPLE_BYTES): FallbackReport {
        require(sampleBytes in 1..reader.limits.maxSingleReadBytes) { "sampleBytes must be within the read limit" }
        val data = reader.readFirstBytes(sampleBytes)
        val size = reader.size
        if (data.isEmpty()) return FallbackReport(if (size == UNKNOWN_SIZE) 0 else size, 0, 0.0, 0.0, 0.0, emptyList(), emptyList(), "", "The file is empty")

        val counts = LongArray(256)
        for (b in data) counts[b.toInt() and 0xFF]++
        val n = data.size.toDouble()
        var entropy = 0.0
        for (c in counts) if (c > 0) { val p = c / n; entropy -= p * (ln(p) / ln(2.0)) }
        val printable = (0x20..0x7E).sumOf { counts[it] } + counts[9] + counts[10] + counts[13]
        val top = counts.indices.filter { counts[it] > 0 }.sortedByDescending { counts[it] }.take(5).map { ByteFrequency(it, counts[it]) }
        val nulRatio = counts[0] / n
        val printableRatio = printable / n
        val head = data.copyOf(minOf(data.size, 64)).joinToString(" ") { String.format("%02X", it.toInt() and 0xFF) }

        val verdict = when {
            entropy > 7.5 -> "Very high entropy: probably compressed or encrypted data"
            nulRatio > 0.3 -> "Mostly zero bytes: sparse data, padding, or a fixed-width binary structure"
            printableRatio > 0.9 -> "Mostly printable characters, but not recognised as a known text format"
            else -> "Unrecognised binary data"
        }
        return FallbackReport(size, data.size, entropy, printableRatio, nulRatio, top, strings(data), head, verdict)
    }

    /** Printable ASCII runs and UTF-16LE runs of at least 5 characters, like the Unix `strings` tool. */
    fun strings(data: ByteArray, maxStrings: Int = MAX_STRINGS): List<ExtractedString> {
        val out = ArrayList<ExtractedString>()
        val sb = StringBuilder()
        var start = 0
        fun flush(end: Int, utf16: Boolean) {
            if (sb.length >= MIN_STRING && out.size < maxStrings) out += ExtractedString(start.toLong(), sb.toString(), utf16)
            sb.setLength(0)
        }
        var i = 0
        while (i < data.size) {
            val v = data[i].toInt() and 0xFF
            if (v in 0x20..0x7E || v == 9) { if (sb.isEmpty()) start = i; if (sb.length < MAX_STRING_CHARS) sb.append(v.toChar()) }
            else flush(i, false)
            i++
        }
        flush(i, false)

        // UTF-16LE: printable ASCII character followed by a zero byte.
        i = 0
        while (i + 1 < data.size && out.size < maxStrings) {
            val v = data[i].toInt() and 0xFF
            if (v in 0x20..0x7E && data[i + 1].toInt() == 0) { if (sb.isEmpty()) start = i; if (sb.length < MAX_STRING_CHARS) sb.append(v.toChar()); i += 2 }
            else { flush(i, true); i++ }
        }
        flush(i, true)
        return out.sortedBy { it.offset }
    }
}
