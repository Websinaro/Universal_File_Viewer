package com.universalfileviewer.core.encoding

import com.universalfileviewer.core.common.u8
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * @property name a Java charset name usable with `Charset.forName`
 * @property bomLength number of leading BOM bytes to skip when decoding
 */
data class TextEncodingInfo(
    val name: String,
    val confidence: Double,
    val bomLength: Int = 0,
) {
    val hasBom: Boolean get() = bomLength > 0
}

/** Detects text encodings from a byte sample: BOMs first, then structural evidence. */
object EncodingDetector {

    /**
     * @param sample the leading bytes of the file
     * @param sampleIsComplete false if the sample is a prefix of a longer file (a multi-byte
     *   sequence may then be cut off at the end)
     * @return the most likely encoding, or null if the data does not look like text in any encoding
     */
    fun detect(sample: ByteArray, sampleIsComplete: Boolean = true): TextEncodingInfo? {
        val n = sample.size
        if (n == 0) return null

        // 1. Byte order marks. Check UTF-32LE (FF FE 00 00) before UTF-16LE (FF FE).
        if (n >= 3 && sample.u8(0) == 0xEF && sample.u8(1) == 0xBB && sample.u8(2) == 0xBF) return TextEncodingInfo("UTF-8", 1.0, 3)
        if (n >= 4 && sample.u8(0) == 0xFF && sample.u8(1) == 0xFE && sample.u8(2) == 0 && sample.u8(3) == 0) return TextEncodingInfo("UTF-32LE", 1.0, 4)
        if (n >= 4 && sample.u8(0) == 0 && sample.u8(1) == 0 && sample.u8(2) == 0xFE && sample.u8(3) == 0xFF) return TextEncodingInfo("UTF-32BE", 1.0, 4)
        if (n >= 2 && sample.u8(0) == 0xFF && sample.u8(1) == 0xFE) return TextEncodingInfo("UTF-16LE", 1.0, 2)
        if (n >= 2 && sample.u8(0) == 0xFE && sample.u8(1) == 0xFF) return TextEncodingInfo("UTF-16BE", 1.0, 2)

        // 2. BOM-less UTF-16: ASCII-heavy text puts NUL bytes at every other position.
        detectUtf16WithoutBom(sample)?.let { return it }

        // 3. Any other NUL byte means binary data.
        if (sample.any { it.toInt() == 0 }) return null

        // 4. UTF-8 (strictly validated) or pure ASCII.
        val ascii = sample.all { it.toInt() >= 0 }
        if (ascii) return TextEncodingInfo("US-ASCII", 0.9)
        if (isValidUtf8(sample, if (sampleIsComplete) n else trimIncompleteTail(sample)))
            return TextEncodingInfo("UTF-8", 0.95)

        // 5. Legacy single-byte text. Weak evidence: only claimed when it is not obviously binary.
        val high = sample.count { it.toInt() < 0 }
        return if (high.toDouble() / n < 0.3) TextEncodingInfo("windows-1252", 0.4) else null
    }

    private fun detectUtf16WithoutBom(sample: ByteArray): TextEncodingInfo? {
        val n = sample.size - (sample.size % 2)
        if (n < 4) return null
        var evenNul = 0
        var oddNul = 0
        var i = 0
        while (i < n) {
            if (sample[i].toInt() == 0) evenNul++
            if (sample[i + 1].toInt() == 0) oddNul++
            i += 2
        }
        val pairs = n / 2
        val name = when {
            oddNul * 10 >= pairs * 3 && evenNul * 20 <= pairs -> "UTF-16LE" // low byte first: NULs at odd positions
            evenNul * 10 >= pairs * 3 && oddNul * 20 <= pairs -> "UTF-16BE"
            else -> return null
        }
        // Verify by strict decoding so random binary with many zeros is not mistaken for text.
        return try {
            val cs = java.nio.charset.Charset.forName(name)
            cs.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(sample, 0, n))
            TextEncodingInfo(name, 0.8)
        } catch (e: CharacterCodingException) {
            null
        }
    }

    private fun isValidUtf8(b: ByteArray, length: Int): Boolean =
        try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(b, 0, length))
            true
        } catch (e: CharacterCodingException) {
            false
        }

    /** If the sample ends in the middle of a multi-byte UTF-8 sequence, returns the length without it. */
    private fun trimIncompleteTail(b: ByteArray): Int {
        val len = b.size
        var i = len - 1
        val stop = maxOf(0, len - 4)
        while (i >= stop) {
            val c = b.u8(i)
            if (c < 0x80) return len
            if (c >= 0xC0) {
                val need = when {
                    c >= 0xF0 -> 4
                    c >= 0xE0 -> 3
                    else -> 2
                }
                return if (i + need > len) i else len
            }
            i-- // continuation byte: keep looking for its lead byte
        }
        return len
    }
}
