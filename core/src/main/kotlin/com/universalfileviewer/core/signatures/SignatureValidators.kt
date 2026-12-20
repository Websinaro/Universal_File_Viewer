package com.universalfileviewer.core.signatures

import com.universalfileviewer.core.common.hasAscii
import com.universalfileviewer.core.common.indexOfAscii
import com.universalfileviewer.core.common.u16be
import com.universalfileviewer.core.common.u16le
import com.universalfileviewer.core.common.u32be
import com.universalfileviewer.core.common.u32le
import com.universalfileviewer.core.common.u8

/** Format-specific header checks. A signature match without these is only a claim. */
object SignatureValidators {

    private val valid = Validation.Valid
    private fun invalid(reason: String) = Validation.Invalid(reason)

    val png: HeaderValidator = { c ->
        val h = c.head
        when {
            h.size < 33 -> invalid("The file ends before the PNG header chunk is complete")
            h.u32be(8) != 13L || !h.hasAscii("IHDR", 12) -> invalid("The first PNG chunk is not a valid IHDR")
            h.u32be(16) == 0L || h.u32be(20) == 0L -> invalid("The PNG declares a zero width or height")
            else -> valid
        }
    }

    val jpeg: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 4) invalid("The file ends right after the JPEG signature")
        else if (h.u8(3) < 0xC0 || h.u8(3) == 0xFF) invalid("The JPEG has no valid marker after the start-of-image marker")
        else valid
    }

    val gif: HeaderValidator = { c ->
        if (c.head.size < 13) invalid("The file ends before the GIF screen descriptor") else valid
    }

    val bmp: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 18) invalid("The file ends before the BMP header")
        else if (h.u32le(14) !in setOf(12L, 40L, 52L, 56L, 64L, 108L, 124L)) invalid("The BMP has an unknown DIB header size")
        else valid
    }

    val ico: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 22) invalid("The file ends before the first icon entry")
        else if (h.u16le(4) !in 1..1024) invalid("The icon declares an implausible image count")
        else if (h.u8(9) != 0) invalid("The icon directory entry has a non-zero reserved byte")
        else valid
    }

    val tiff: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 8) invalid("The file ends before the TIFF header is complete")
        else {
            val little = h.u8(0) == 'I'.code
            val ifd = if (little) h.u32le(4) else h.u32be(4)
            if (ifd < 8 || ifd >= c.fileSize) invalid("The TIFF first-directory offset is outside the file") else valid
        }
    }

    val pdf: HeaderValidator = { c ->
        val h = c.head
        val m = c.matchOffset
        if (h.size < m + 8) invalid("The file ends inside the PDF header")
        else if (h.u8(m + 5) != '1'.code && h.u8(m + 5) != '2'.code || h.u8(m + 6) != '.'.code) invalid("The PDF version number is malformed")
        else valid
    }

    val zip: HeaderValidator = { c ->
        val h = c.head
        when {
            h.hasAscii("PK\u0003\u0004", 0) -> when {
                h.size < 30 -> invalid("The file ends inside the first ZIP entry header")
                30L + h.u16le(26) > c.fileSize -> invalid("The first ZIP entry name runs past the end of the file")
                else -> valid
            }
            h.hasAscii("PK\u0005\u0006", 0) -> if (c.fileSize >= 22) valid else invalid("The empty ZIP end record is truncated")
            else -> valid
        }
    }

    val gzip: HeaderValidator = { c ->
        if (c.head.size < 10) invalid("The file ends inside the gzip header")
        else if (c.head.u8(2) != 8) invalid("The gzip compression method is not deflate")
        else valid
    }

    val bzip2: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 10) invalid("The file ends inside the bzip2 header")
        else if (h.u8(3) !in '1'.code..'9'.code) invalid("The bzip2 block-size digit is invalid")
        else if (!(h.u8(4) == 0x31 && h.u8(5) == 0x41 && h.u8(6) == 0x59 && h.u8(7) == 0x26 && h.u8(8) == 0x53 && h.u8(9) == 0x59)) invalid("The bzip2 block magic is missing")
        else valid
    }

    val sevenZip: HeaderValidator = { c ->
        if (c.head.size < 32) invalid("The file ends before the 7z start header")
        else if (c.head.u8(6) != 0) invalid("Unsupported 7z major version")
        else valid
    }

    val tarUstar: HeaderValidator = { c ->
        if (c.head.size < 512) invalid("The file is shorter than one tar block")
        else if (!TarHeader.checksumMatches(c.head)) invalid("The tar header checksum does not match")
        else valid
    }

    val elf: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 20) invalid("The file ends inside the ELF header")
        else if (h.u8(4) !in 1..2) invalid("Invalid ELF class")
        else if (h.u8(5) !in 1..2) invalid("Invalid ELF byte order")
        else if (h.u8(6) != 1) invalid("Invalid ELF version")
        else valid
    }

    val pe: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 64) invalid("The file ends inside the DOS header")
        else {
            val lfanew = h.u32le(0x3C)
            when {
                lfanew < 64 || lfanew + 4 > c.fileSize -> invalid("The DOS header points to a PE header outside the file (legacy DOS program or damaged file)")
                lfanew + 4 <= h.size && !h.hasAscii("PE\u0000\u0000", lfanew.toInt()) -> invalid("The DOS header does not lead to a PE signature (legacy DOS/NE program or damaged file)")
                else -> valid
            }
        }
    }

    val glb: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 12) invalid("The file ends inside the GLB header")
        else if (h.u32le(4) != 2L) invalid("Unsupported GLB container version ${h.u32le(4)}")
        else if (h.u32le(8) > c.fileSize) invalid("The GLB declares ${h.u32le(8)} bytes but the file is shorter (truncated)")
        else valid
    }

    val wasm: HeaderValidator = { c ->
        if (c.head.size < 8) invalid("The file ends inside the WebAssembly header")
        else if (c.head.u32le(4) != 1L) invalid("Unsupported WebAssembly version")
        else valid
    }

    val javaClass: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 10) invalid("The file ends inside the class header")
        // Mach-O universal binaries share the 0xCAFEBABE magic; there bytes 4..7 are a small architecture count.
        else if (h.u16be(6) !in 44..120) invalid("Not a Java class (version out of range; possibly a Mach-O universal binary)")
        else valid
    }

    /** Mach-O universal ("fat") binaries share 0xCAFEBABE with Java classes; there bytes 4..7 count the architectures. */
    val machoFat: HeaderValidator = { c ->
        if (c.head.size < 8) invalid("The file ends inside the Mach-O universal header")
        else if (c.head.u32be(4) !in 1L..43L) invalid("Not a Mach-O universal binary")
        else valid
    }

    val dex: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 8) invalid("The file ends inside the DEX header")
        else if (!(h.u8(4) in '0'.code..'9'.code && h.u8(5) in '0'.code..'9'.code && h.u8(6) in '0'.code..'9'.code && h.u8(7) == 0)) invalid("The DEX version string is malformed")
        else valid
    }

    val sqlite: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 100) invalid("The file is shorter than the SQLite database header")
        else {
            val page = h.u16be(16)
            if (page == 1 || (page in 512..32768 && (page and (page - 1)) == 0)) valid
            else invalid("The SQLite page size is invalid")
        }
    }

    val midi: HeaderValidator = { c ->
        if (c.head.size < 14) invalid("The file ends inside the MIDI header")
        else if (c.head.u32be(4) != 6L) invalid("The MIDI header chunk length is not 6")
        else valid
    }

    val flac: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 8) invalid("The file ends inside the FLAC header")
        else if ((h.u8(4) and 0x7F) != 0) invalid("The first FLAC metadata block is not STREAMINFO")
        else valid
    }

    val id3: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 10) invalid("The file ends inside the ID3 tag header")
        else if (h.u8(3) !in 2..4 || h.u8(4) == 0xFF) invalid("Unsupported ID3 version")
        else if ((6..9).any { h.u8(it) >= 0x80 }) invalid("The ID3 tag size is not a valid syncsafe integer")
        else valid
    }

    val mpegAudioFrame: HeaderValidator = { c ->
        val h = c.head
        if (h.size < 4) invalid("The file ends inside the MPEG audio frame header")
        else {
            val version = (h.u8(1) shr 3) and 3
            val layer = (h.u8(1) shr 1) and 3
            val bitrate = (h.u8(2) shr 4) and 0xF
            val rate = (h.u8(2) shr 2) and 3
            if (version == 1 || layer == 0 || bitrate == 0xF || rate == 3) invalid("Invalid MPEG audio frame header") else valid
        }
    }

    val aacAdts: HeaderValidator = { c ->
        if (c.head.size < 7) invalid("The file ends inside the ADTS header")
        else if (((c.head.u8(2) shr 2) and 0xF) >= 13) invalid("Invalid ADTS sampling-frequency index")
        else valid
    }

    val ogg: HeaderValidator = { c ->
        if (c.head.size < 27) invalid("The file ends inside the first Ogg page header")
        else if (c.head.u8(4) != 0) invalid("Unsupported Ogg stream structure version")
        else valid
    }

    val ole2: HeaderValidator = { c ->
        if (c.head.size < 512) invalid("The file is shorter than the OLE2 header")
        else if (c.head.u16le(28) != 0xFFFE) invalid("The OLE2 byte-order mark is invalid")
        else valid
    }

    val ply: HeaderValidator = { c ->
        if (c.head.indexOfAscii("format ", 0, 200) < 0) invalid("The PLY header has no format line") else valid
    }

    val rtf: HeaderValidator = { c ->
        if (c.head.size < 6) invalid("The file ends inside the RTF header") else valid
    }
}

/** Tar header helpers (also used for old v7 archives that have no "ustar" magic). */
object TarHeader {
    fun checksumMatches(block: ByteArray): Boolean {
        if (block.size < 512) return false
        val stored = parseOctal(block, 148, 8)
        if (stored < 0) return false
        var sum = 0L
        for (i in 0 until 512) sum += if (i in 148..155) 0x20 else block.u8(i)
        return sum == stored
    }

    /** Parses a NUL/space padded octal field; returns -1 if it holds no octal digits. */
    fun parseOctal(b: ByteArray, from: Int, len: Int): Long {
        var i = from
        val end = minOf(from + len, b.size)
        while (i < end && b.u8(i) == 0x20) i++
        var value = 0L
        var digits = 0
        while (i < end && b.u8(i) in '0'.code..'7'.code) {
            value = value * 8 + (b.u8(i) - '0'.code)
            digits++
            i++
        }
        if (digits == 0) return -1
        if (i < end && b.u8(i) != 0 && b.u8(i) != 0x20) return -1
        return value
    }
}
