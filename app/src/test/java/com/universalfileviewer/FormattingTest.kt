package com.universalfileviewer

import com.universalfileviewer.features.preview.ancestorsOf
import com.universalfileviewer.ui.util.formatBytes
import com.universalfileviewer.ui.util.formatBytesExact
import com.universalfileviewer.ui.util.formatHexOffset
import com.universalfileviewer.ui.util.formatRelativeTime
import com.universalfileviewer.ui.util.parseLineColumn
import com.universalfileviewer.ui.util.parseOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormattingTest {
    @Test fun formatsBytes() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("1023 B", formatBytes(1023))
        assertEquals("1.0 KiB", formatBytes(1024))
        assertEquals("1.5 MiB", formatBytes(1_572_864))
        assertEquals("Unknown", formatBytes(-1))
        assertEquals("1 byte", formatBytesExact(1))
        assertEquals("1,234 bytes", formatBytesExact(1234))
    }

    @Test fun formatsHexOffsets() {
        assertEquals("0x0000001F", formatHexOffset(31))
        assertEquals("0x00FF", formatHexOffset(255, 4))
    }

    @Test fun parsesOffsets() {
        assertEquals(8000L, parseOffset("8000"))
        assertEquals(0x1F40L, parseOffset("0x1F40"))
        assertEquals(0x1F40L, parseOffset("1F40h"))
        assertEquals(1_000_000L, parseOffset("1_000_000"))
        assertNull(parseOffset(""))
        assertNull(parseOffset("-5"))
        assertNull(parseOffset("0x"))
        assertNull(parseOffset("0xZZ"))
        assertNull(parseOffset("12abc"))
    }

    @Test fun parsesLineColumn() {
        assertEquals(Pair(119L, 0), parseLineColumn("120"))
        assertEquals(Pair(119L, 7), parseLineColumn("120:8"))
        assertEquals(Pair(0L, 0), parseLineColumn("1,1"))
        assertNull(parseLineColumn("0"))
        assertNull(parseLineColumn("abc"))
        assertNull(parseLineColumn("1:2:3"))
    }

    @Test fun formatsRelativeTime() {
        assertEquals("just now", formatRelativeTime(100_000, 90_000))
        assertEquals("5 min ago", formatRelativeTime(1_000_000, 700_000))
        assertEquals("2 h ago", formatRelativeTime(10_000_000, 2_800_000))
        assertEquals("", formatRelativeTime(10_000, 0))
    }

    @Test fun splitsJsonPathsIntoAncestors() {
        val (a, idx) = ancestorsOf("$.users[3].name")
        assertEquals(listOf("$", "$.users", "$.users[3]"), a)
        assertEquals(listOf("$.users" to 3), idx)

        val (q, _) = ancestorsOf("$[\"a b\"][\"c.d\"]")
        assertEquals(listOf("$", "$[\"a b\"]"), q)

        assertEquals(emptyList<String>(), ancestorsOf("$").first)
    }
}

class DurationFormattingTest {
    @Test fun formatsDurations() {
        org.junit.Assert.assertEquals("0:00", com.universalfileviewer.ui.util.formatDuration(-5))
        org.junit.Assert.assertEquals("1:05", com.universalfileviewer.ui.util.formatDuration(65_000))
        org.junit.Assert.assertEquals("1:02:05", com.universalfileviewer.ui.util.formatDuration(3_725_000))
    }
}
