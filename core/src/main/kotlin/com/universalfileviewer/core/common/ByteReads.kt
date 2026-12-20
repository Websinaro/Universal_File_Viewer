package com.universalfileviewer.core.common

// Bounds are the caller's responsibility: every call site checks the array size first.

internal fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF
internal fun ByteArray.u16le(i: Int): Int = u8(i) or (u8(i + 1) shl 8)
internal fun ByteArray.u16be(i: Int): Int = (u8(i) shl 8) or u8(i + 1)
internal fun ByteArray.u32le(i: Int): Long =
    u8(i).toLong() or (u8(i + 1).toLong() shl 8) or (u8(i + 2).toLong() shl 16) or (u8(i + 3).toLong() shl 24)
internal fun ByteArray.u32be(i: Int): Long =
    (u8(i).toLong() shl 24) or (u8(i + 1).toLong() shl 16) or (u8(i + 2).toLong() shl 8) or u8(i + 3).toLong()

/** True if the ASCII string [s] is present at [at] (false if it would run past the end). */
internal fun ByteArray.hasAscii(s: String, at: Int): Boolean {
    if (at < 0 || at + s.length > size) return false
    for (i in s.indices) if (this[at + i].toInt() != s[i].code) return false
    return true
}

/** Index of the first occurrence of ASCII [s] within [from, until), or -1. */
internal fun ByteArray.indexOfAscii(s: String, from: Int = 0, until: Int = size): Int {
    val last = minOf(until, size) - s.length
    var i = maxOf(from, 0)
    while (i <= last) {
        if (hasAscii(s, i)) return i
        i++
    }
    return -1
}
