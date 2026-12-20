package com.universalfileviewer.core.classification

import com.universalfileviewer.core.encoding.EncodingDetector
import com.universalfileviewer.core.encoding.TextEncodingInfo
import java.nio.charset.Charset

enum class ContentKind { EMPTY, TEXT, BINARY }

data class ContentClassification(
    val kind: ContentKind,
    val encoding: TextEncodingInfo?,
    val sampleSize: Int,
    /** Fraction of bytes that are NUL. */
    val nulRatio: Double,
    /** Fraction of bytes that are control characters other than tab, CR, LF, FF, ESC, BS. */
    val controlRatio: Double,
)

/** Decides whether a byte sample is text (and in which encoding), binary data, or empty. */
object ContentClassifier {

    private const val MAX_CONTROL_RATIO = 0.02

    fun classify(sample: ByteArray, sampleIsComplete: Boolean = true): ContentClassification {
        val n = sample.size
        if (n == 0) return ContentClassification(ContentKind.EMPTY, null, 0, 0.0, 0.0)

        var nul = 0
        var control = 0
        for (b in sample) {
            val v = b.toInt() and 0xFF
            if (v == 0) nul++
            else if (v < 0x20 && v != 0x09 && v != 0x0A && v != 0x0D && v != 0x0C && v != 0x1B && v != 0x08) control++
        }
        val nulRatio = nul.toDouble() / n
        val controlRatio = control.toDouble() / n

        val encoding = EncodingDetector.detect(sample, sampleIsComplete)
        val isWide = encoding != null && (encoding.name.startsWith("UTF-16") || encoding.name.startsWith("UTF-32"))

        val text = when {
            encoding == null -> false
            isWide -> decodedLooksLikeText(sample, encoding)
            else -> controlRatio <= MAX_CONTROL_RATIO
        }
        return if (text) ContentClassification(ContentKind.TEXT, encoding, n, nulRatio, controlRatio)
        else ContentClassification(ContentKind.BINARY, null, n, nulRatio, controlRatio)
    }

    private fun decodedLooksLikeText(sample: ByteArray, enc: TextEncodingInfo): Boolean {
        val bytes = sample.size - enc.bomLength
        val unit = if (enc.name.startsWith("UTF-32")) 4 else 2
        val usable = bytes - bytes % unit
        if (usable <= 0) return true
        val s = String(sample, enc.bomLength, usable, Charset.forName(enc.name))
        val bad = s.count { it.code < 0x20 && it != '\t' && it != '\n' && it != '\r' && it != '\u000C' && it != '\u001B' && it != '\b' }
        return bad.toDouble() / maxOf(1, s.length) <= MAX_CONTROL_RATIO
    }
}
