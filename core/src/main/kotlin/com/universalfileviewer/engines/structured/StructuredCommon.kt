package com.universalfileviewer.engines.structured

import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.engines.text.TextLayout

/** A parse error with a human-readable position. */
class StructuredParseException(
    message: String,
    val offset: Int,
    val line: Int,
    val column: Int,
) : Exception("$message (line $line, column $column)")

/** The file is larger than the in-memory parsers accept; show it as text instead. */
class StructuredTooLargeException(val size: Long, val limit: Long) :
    Exception("The file is $size bytes; structured view is limited to $limit bytes")

/** Limits that keep parsing of untrusted input bounded. */
class ParseLimits(
    val maxBytes: Long = 8L * 1024 * 1024,
    val maxDepth: Int = 128,
    val maxNodes: Int = 2_000_000,
)

internal fun positionError(text: String, offset: Int, message: String): StructuredParseException {
    var line = 1
    var col = 1
    val end = minOf(offset, text.length)
    for (i in 0 until end) {
        if (text[i] == '\n') { line++; col = 1 } else col++
    }
    return StructuredParseException(message, offset, line, col)
}

/** Reads a whole (small) file as text for the in-memory parsers, enforcing [limits]. */
internal fun readWholeText(reader: SafeByteReader, layout: TextLayout, limits: ParseLimits): String {
    val size = reader.size
    if (size > limits.maxBytes) throw StructuredTooLargeException(size, limits.maxBytes)
    val bytes = reader.readRange(layout.bomLength.toLong().coerceAtMost(size), (size - layout.bomLength).coerceAtLeast(0).toInt())
    return String(bytes, layout.charset)
}
