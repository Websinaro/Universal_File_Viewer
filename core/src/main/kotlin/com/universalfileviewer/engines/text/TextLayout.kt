package com.universalfileviewer.engines.text

import com.universalfileviewer.core.encoding.TextEncodingInfo
import java.nio.charset.Charset

/** How a text file's bytes map to characters and line breaks. */
class TextLayout(
    val charset: Charset,
    /** Bytes per code unit: 1 (UTF-8, ASCII, 8-bit), 2 (UTF-16) or 4 (UTF-32). */
    val unit: Int,
    val bigEndian: Boolean,
    val bomLength: Int,
) {
    /** Is the code unit starting at [i] in [b] a line feed (U+000A)? */
    fun isNewline(b: ByteArray, i: Int): Boolean = when (unit) {
        1 -> b[i].toInt() == 0x0A
        2 -> if (bigEndian) b[i].toInt() == 0 && b[i + 1].toInt() == 0x0A else b[i].toInt() == 0x0A && b[i + 1].toInt() == 0
        else -> if (bigEndian) b[i].toInt() == 0 && b[i + 1].toInt() == 0 && b[i + 2].toInt() == 0 && b[i + 3].toInt() == 0x0A
        else b[i].toInt() == 0x0A && b[i + 1].toInt() == 0 && b[i + 2].toInt() == 0 && b[i + 3].toInt() == 0
    }

    /** Index of the next line feed at or after [from] (stepping by [unit]), or `b.size` if none. */
    fun nextNewline(b: ByteArray, from: Int): Int {
        var i = from
        val last = b.size - unit
        while (i <= last) {
            if (isNewline(b, i)) return i
            i += unit
        }
        return b.size
    }

    companion object {
        val UTF8 = TextLayout(Charsets.UTF_8, 1, false, 0)

        /** Builds a layout from a detected encoding; null means UTF-8. */
        fun of(encoding: TextEncodingInfo?): TextLayout {
            if (encoding == null) return UTF8
            val name = encoding.name
            val unit = when {
                name.startsWith("UTF-32") -> 4
                name.startsWith("UTF-16") -> 2
                else -> 1
            }
            return TextLayout(Charset.forName(name), unit, name.endsWith("BE"), encoding.bomLength)
        }
    }
}
