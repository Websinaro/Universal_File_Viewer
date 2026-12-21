package com.universalfileviewer.engines.executable

import com.universalfileviewer.core.fileaccess.SafeByteReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

class SectionInfo(val name: String, val virtualAddress: Long, val fileOffset: Long, val size: Long, val flags: String)

/** Header-level facts about an executable. Nothing is ever executed, loaded or installed. */
class ExecutableReport(
    val kind: String,
    val fields: List<Pair<String, String>>,
    val sections: List<SectionInfo>,
    val warnings: List<String>,
)

private class Malformed(message: String) : Exception(message)

/** Bounds-checked little/big-endian view over a byte array; any out-of-range read is a [Malformed] header. */
private class Bin(private val b: ByteArray, order: ByteOrder) {
    private val buf = ByteBuffer.wrap(b).order(order)
    val size get() = b.size
    private fun need(off: Long, n: Int) { if (off < 0 || off + n > b.size) throw Malformed("Header is truncated (needs byte ${off + n} of ${b.size})") }
    fun u8(o: Long): Int { need(o, 1); return b[o.toInt()].toInt() and 0xFF }
    fun u16(o: Long): Int { need(o, 2); return buf.getShort(o.toInt()).toInt() and 0xFFFF }
    fun u32(o: Long): Long { need(o, 4); return buf.getInt(o.toInt()).toLong() and 0xFFFFFFFFL }
    fun u64(o: Long): Long { need(o, 8); return buf.getLong(o.toInt()) }
    fun cstr(o: Long, max: Int = 256): String {
        if (o < 0 || o >= b.size) return ""
        var e = o.toInt()
        while (e < b.size && e - o < max && b[e].toInt() != 0) e++
        return String(b, o.toInt(), e - o.toInt(), Charsets.ISO_8859_1).filter { it.code in 0x20..0x7E }
    }
}

object ExecutableInspector {
    const val MAX_SECTIONS = 2000
    private const val MAX_TABLE_BYTES = 1 shl 20
    val SUPPORTED_IDS = setOf("pe", "elf", "dex", "class", "wasm")

    fun inspect(reader: SafeByteReader, formatId: String): ExecutableReport? = try {
        when (formatId) {
            "elf" -> elf(reader)
            "pe" -> pe(reader)
            "dex" -> dex(reader)
            "class" -> javaClass(reader)
            "wasm" -> wasm(reader)
            else -> null
        }
    } catch (e: Malformed) {
        ExecutableReport(formatId.uppercase(Locale.ROOT), emptyList(), emptyList(), listOf(e.message ?: "Malformed header"))
    }

    private fun hex(v: Long) = "0x" + java.lang.Long.toHexString(v).uppercase(Locale.ROOT)

    // ---- ELF ---------------------------------------------------------------------------------

    private fun elf(r: SafeByteReader): ExecutableReport {
        val head = r.readFirstBytes(64)
        if (head.size < 20) throw Malformed("File too small for an ELF header")
        val is64 = head[4].toInt() == 2
        val big = head[5].toInt() == 2
        val order = if (big) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
        if (is64 && head.size < 64) throw Malformed("File too small for an ELF64 header")
        val h = Bin(head, order)
        val type = h.u16(16)
        val machine = h.u16(18)
        val entry = if (is64) h.u64(24) else h.u32(24)
        val shoff = if (is64) h.u64(40) else h.u32(32)
        val shentsize = if (is64) h.u16(58) else h.u16(46)
        var shnum = if (is64) h.u16(60) else h.u16(48)
        val shstrndx = if (is64) h.u16(62) else h.u16(50)
        val warnings = ArrayList<String>()

        val fields = listOf(
            "Class" to if (is64) "64-bit" else "32-bit",
            "Byte order" to if (big) "big-endian" else "little-endian",
            "Type" to when (type) { 1 -> "relocatable object"; 2 -> "executable"; 3 -> "shared object / PIE"; 4 -> "core dump"; else -> "type $type" },
            "Machine" to (ELF_MACHINES[machine] ?: "machine $machine"),
            "OS ABI" to (ELF_OSABI[h.u8(7)] ?: "ABI ${h.u8(7)}"),
            "Entry point" to hex(entry),
        )

        val sections = ArrayList<SectionInfo>()
        val expected = if (is64) 64 else 40
        if (shoff == 0L || shnum == 0) {
            warnings += "No section header table (stripped or minimal binary)"
        } else if (shentsize < expected) {
            warnings += "Section header entry size $shentsize is too small"
        } else {
            if (shnum > MAX_SECTIONS) { warnings += "Only the first $MAX_SECTIONS of $shnum sections are shown"; shnum = MAX_SECTIONS }
            val tableBytes = shnum.toLong() * shentsize
            if (shoff + tableBytes > r.size || tableBytes > MAX_TABLE_BYTES) {
                warnings += "The section header table lies outside the file (truncated or damaged)"
            } else {
                val t = Bin(r.readRange(shoff, tableBytes.toInt()), order)
                fun at(i: Int) = i.toLong() * shentsize
                // Names live in the section header string table.
                var strings = Bin(ByteArray(0), order)
                if (shstrndx in 0 until shnum) {
                    val so = if (is64) t.u64(at(shstrndx) + 24) else t.u32(at(shstrndx) + 16)
                    val ss = if (is64) t.u64(at(shstrndx) + 32) else t.u32(at(shstrndx) + 20)
                    if (so >= 0 && ss in 0..MAX_TABLE_BYTES && so + ss <= r.size) strings = Bin(r.readRange(so, ss.toInt()), order)
                    else warnings += "The section name table is outside the file"
                }
                for (i in 0 until shnum) {
                    val o = at(i)
                    val nameIdx = t.u32(o)
                    val flags = if (is64) t.u64(o + 8) else t.u32(o + 8)
                    val addr = if (is64) t.u64(o + 16) else t.u32(o + 12)
                    val off = if (is64) t.u64(o + 24) else t.u32(o + 16)
                    val size = if (is64) t.u64(o + 32) else t.u32(o + 20)
                    val f = buildString {
                        if (flags and 2L != 0L) append('A'); if (flags and 1L != 0L) append('W'); if (flags and 4L != 0L) append('X')
                    }
                    sections += SectionInfo(strings.cstr(nameIdx).ifEmpty { if (i == 0) "(null)" else "#$i" }, addr, off, size, f)
                }
            }
        }
        return ExecutableReport("ELF", fields, sections, warnings)
    }

    // ---- PE ----------------------------------------------------------------------------------

    private fun pe(r: SafeByteReader): ExecutableReport {
        val dos = r.readFirstBytes(64)
        if (dos.size < 64) throw Malformed("File too small for a DOS header")
        val lfanew = Bin(dos, ByteOrder.LITTLE_ENDIAN).u32(0x3C)
        if (lfanew + 24 > r.size) throw Malformed("The PE header offset $lfanew lies outside the file")
        val take = minOf(r.size - lfanew, 4096L + 40L * 96).toInt()
        val p = Bin(r.readRange(lfanew, take), ByteOrder.LITTLE_ENDIAN)
        if (p.u32(0) != 0x00004550L) throw Malformed("The PE signature is missing at offset $lfanew")
        val machine = p.u16(4)
        val nsec = p.u16(6)
        val stamp = p.u32(8)
        val optSize = p.u16(20)
        val chars = p.u16(22)
        val warnings = ArrayList<String>()
        val fields = ArrayList<Pair<String, String>>()
        fields += "Machine" to (PE_MACHINES[machine] ?: hex(machine.toLong()))
        fields += "Kind" to if (chars and 0x2000 != 0) "DLL" else if (chars and 0x0002 != 0) "executable" else "object / image"
        if (stamp != 0L) fields += "Timestamp" to java.time.Instant.ofEpochSecond(stamp).toString() + " (can be forged)"

        if (optSize >= 70) {
            val magic = p.u16(24)
            val plus = magic == 0x20b
            if (magic != 0x10b && !plus) warnings += "Unknown optional header magic ${hex(magic.toLong())}"
            fields += "Format" to if (plus) "PE32+ (64-bit)" else "PE32 (32-bit)"
            fields += "Entry point (RVA)" to hex(p.u32(24 + 16))
            fields += "Image base" to hex(if (plus) p.u64(24 + 24) else p.u32(24 + 28))
            val sub = p.u16(24 + 68)
            fields += "Subsystem" to (PE_SUBSYSTEMS[sub] ?: "subsystem $sub")
            val dirCountAt = if (plus) 24 + 108 else 24 + 92
            val dirStart = if (plus) 24 + 112 else 24 + 96
            if (optSize >= dirStart - 24 + 15 * 8 && p.u32(dirCountAt.toLong()) > 14 && p.u32((dirStart + 14 * 8).toLong()) != 0L) {
                fields += "Runtime" to ".NET (managed code)"
            }
        } else warnings += "Optional header is missing or too small"

        val sections = ArrayList<SectionInfo>()
        val secStart = 24L + optSize
        val count = minOf(nsec, MAX_SECTIONS)
        for (i in 0 until count) {
            val o = secStart + 40L * i
            val name = p.cstr(o, 8)
            val c = p.u32(o + 36)
            val f = buildString {
                if (c and 0x20000000L != 0L) append('X'); if (c and 0x40000000L != 0L) append('R'); if (c and 0x80000000L != 0L) append('W')
                if (c and 0x20L != 0L) append(" code")
            }.trim()
            sections += SectionInfo(name, p.u32(o + 12), p.u32(o + 20), p.u32(o + 16), f)
        }
        return ExecutableReport("PE", fields, sections, warnings)
    }

    // ---- DEX / class / WebAssembly --------------------------------------------------------------

    private fun dex(r: SafeByteReader): ExecutableReport {
        val d = r.readFirstBytes(112)
        if (d.size < 112) throw Malformed("File too small for a DEX header")
        val b = Bin(d, ByteOrder.LITTLE_ENDIAN)
        val warnings = ArrayList<String>()
        if (b.u32(40) != 0x12345678L) warnings += "Unusual endian tag ${hex(b.u32(40))}"
        if (b.u32(32) != r.size) warnings += "Header file size ${b.u32(32)} differs from the actual size ${r.size}"
        val fields = listOf(
            "Version" to String(d, 4, 3, Charsets.ISO_8859_1).filter { it.isDigit() },
            "Checksum" to hex(b.u32(8)),
            "Strings" to b.u32(56).toString(), "Types" to b.u32(64).toString(), "Prototypes" to b.u32(72).toString(),
            "Fields" to b.u32(80).toString(), "Methods" to b.u32(88).toString(), "Classes" to b.u32(96).toString(),
        )
        return ExecutableReport("DEX", fields, emptyList(), warnings)
    }

    private fun javaClass(r: SafeByteReader): ExecutableReport {
        val b = Bin(r.readFirstBytes(10), ByteOrder.BIG_ENDIAN)
        val major = b.u16(6)
        val java = when {
            major >= 49 -> "Java ${major - 44}"
            major >= 45 -> "Java 1.${major - 44}"
            else -> "unknown"
        }
        return ExecutableReport("Java class", listOf(
            "Class file version" to "$major.${b.u16(4)}", "Compiled for" to java, "Constant pool entries" to (b.u16(8) - 1).toString(),
        ), emptyList(), emptyList())
    }

    private fun wasm(r: SafeByteReader): ExecutableReport {
        val h = Bin(r.readFirstBytes(8), ByteOrder.LITTLE_ENDIAN)
        val ids = mapOf(1 to "type", 2 to "import", 3 to "function", 4 to "table", 5 to "memory", 6 to "global", 7 to "export",
            8 to "start", 9 to "element", 10 to "code", 11 to "data", 12 to "data count")
        val sections = ArrayList<SectionInfo>()
        val warnings = ArrayList<String>()
        var pos = 8L
        while (pos < r.size && sections.size < MAX_SECTIONS) {
            val hd = Bin(r.readRange(pos, minOf(16L, r.size - pos).toInt()), ByteOrder.LITTLE_ENDIAN)
            val id = hd.u8(0)
            var len = 0L; var shift = 0; var i = 1
            while (true) {
                val byte = hd.u8(i.toLong()); i++
                len = len or ((byte and 0x7F).toLong() shl shift); shift += 7
                if (byte and 0x80 == 0) break
                if (shift > 35) throw Malformed("Invalid section length at offset $pos")
            }
            val start = pos + i
            if (start + len > r.size) { warnings += "Section at offset $pos runs past the end of the file"; break }
            var name = ids[id] ?: "unknown ($id)"
            if (id == 0) {
                val nb = Bin(r.readRange(start, minOf(len, 80L).toInt()), ByteOrder.LITTLE_ENDIAN)
                val n = nb.u8(0)
                name = "custom: " + nb.cstr(1, minOf(n, 70))
            }
            sections += SectionInfo(name, 0, start, len, "")
            pos = start + len
        }
        return ExecutableReport("WebAssembly", listOf("Version" to h.u32(4).toString()), sections, warnings)
    }

    private val ELF_MACHINES = mapOf(3 to "x86", 8 to "MIPS", 20 to "PowerPC", 21 to "PowerPC 64", 40 to "ARM", 42 to "SuperH",
        50 to "IA-64", 62 to "x86-64", 183 to "AArch64", 243 to "RISC-V", 247 to "eBPF", 258 to "LoongArch")
    private val ELF_OSABI = mapOf(0 to "System V", 3 to "Linux", 6 to "Solaris", 9 to "FreeBSD", 12 to "OpenBSD", 97 to "ARM EABI")
    private val PE_MACHINES = mapOf(0x14c to "x86", 0x8664 to "x86-64", 0x1c0 to "ARM", 0x1c4 to "ARM Thumb-2", 0xaa64 to "ARM64", 0x200 to "IA-64", 0x5064 to "RISC-V 64")
    private val PE_SUBSYSTEMS = mapOf(1 to "native", 2 to "Windows GUI", 3 to "Windows console", 5 to "OS/2 console", 7 to "POSIX console",
        9 to "Windows CE", 10 to "EFI application", 11 to "EFI boot driver", 12 to "EFI runtime driver")
}
