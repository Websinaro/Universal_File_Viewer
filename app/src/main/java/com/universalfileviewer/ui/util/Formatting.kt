package com.universalfileviewer.ui.util

import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import java.util.Locale

/** 1536 -> "1.5 KiB". Unknown size -> "Unknown". */
fun formatBytes(bytes: Long): String {
    if (bytes == UNKNOWN_SIZE || bytes < 0) return "Unknown"
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KiB", "MiB", "GiB", "TiB", "PiB")
    var value = bytes.toDouble()
    var i = -1
    while (value >= 1024 && i < units.size - 1) { value /= 1024; i++ }
    return String.format(Locale.US, if (value >= 100) "%.0f %s" else "%.1f %s", value, units[i])
}

/** 1234567 -> "1,234,567 bytes". */
fun formatBytesExact(bytes: Long): String =
    if (bytes == UNKNOWN_SIZE || bytes < 0) "Unknown" else String.format(Locale.US, "%,d byte%s", bytes, if (bytes == 1L) "" else "s")

fun formatCount(n: Long): String = String.format(Locale.US, "%,d", n)

fun formatPercent(fraction: Double): String = String.format(Locale.US, "%d%%", Math.round(fraction * 100))

fun formatHexOffset(offset: Long, width: Int = 8): String =
    "0x" + java.lang.Long.toHexString(offset).uppercase(Locale.US).padStart(width, '0')

/**
 * Parses a user-typed byte offset. "0x1F40" or "1F40h" is hexadecimal, plain digits are decimal.
 * Underscores, commas and spaces are ignored. Returns null for anything invalid or negative.
 */
fun parseOffset(input: String): Long? {
    val t = input.trim().replace("_", "").replace(",", "").replace(" ", "")
    if (t.isEmpty()) return null
    return try {
        when {
            t.startsWith("0x", ignoreCase = true) -> t.substring(2).takeIf { it.isNotEmpty() }?.toLong(16)
            t.endsWith("h", ignoreCase = true) -> t.dropLast(1).takeIf { it.isNotEmpty() }?.toLong(16)
            else -> t.toLong()
        }?.takeIf { it >= 0 }
    } catch (e: NumberFormatException) {
        null
    }
}

/** "120", "120:5" or "120,5" (1-based, as people type) -> zero-based (line, column). */
fun parseLineColumn(input: String): Pair<Long, Int>? {
    val parts = input.trim().split(':', ',', ' ').filter { it.isNotEmpty() }
    if (parts.isEmpty() || parts.size > 2) return null
    val line = parts[0].toLongOrNull() ?: return null
    val col = if (parts.size == 2) parts[1].toIntOrNull() ?: return null else 1
    if (line < 1 || col < 1) return null
    return Pair(line - 1, col - 1)
}

/** Coarse "2 min ago" style text. */
fun formatRelativeTime(nowMillis: Long, thenMillis: Long): String {
    val s = (nowMillis - thenMillis) / 1000
    return when {
        thenMillis <= 0 -> ""
        s < 45 -> "just now"
        s < 3600 -> "${maxOf(1L, s / 60)} min ago"
        s < 86_400 -> "${s / 3600} h ago"
        s < 86_400 * 30 -> "${s / 86_400} d ago"
        else -> "${s / (86_400 * 30)} mo ago"
    }
}

fun formatDateTime(millis: Long): String =
    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(java.util.Date(millis))

/** 3725000 -> "1:02:05", 65000 -> "1:05". Negative values show as 0:00. */
fun formatDuration(millis: Long): String {
    val total = maxOf(0L, millis) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}
