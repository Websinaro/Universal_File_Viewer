package com.universalfileviewer.engines.executable

import com.universalfileviewer.core.fileaccess.InMemoryByteSource
import com.universalfileviewer.core.fileaccess.SafeByteReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutableInspectorTest {
    private fun inspect(b: ByteArray, id: String) = ExecutableInspector.inspect(SafeByteReader(InMemoryByteSource(b)), id)!!
    private fun ExecutableReport.field(k: String) = fields.first { it.first == k }.second

    /** ELF64 little-endian x86-64 with a null section and ".text". */
    private fun elf64(): ByteArray {
        val shstr = "\u0000.shstrtab\u0000.text\u0000".toByteArray()
        val strOff = 64; val shoff = strOff + shstr.size
        val buf = ByteBuffer.allocate(shoff + 3 * 64).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0))
        buf.putShort(16, 2); buf.putShort(18, 62); buf.putLong(24, 0x401000); buf.putLong(40, shoff.toLong())
        buf.putShort(58, 64); buf.putShort(60, 3); buf.putShort(62, 1)
        buf.position(strOff); buf.put(shstr)
        fun sh(i: Int, name: Int, flags: Long, addr: Long, off: Long, size: Long) {
            val o = shoff + i * 64
            buf.putInt(o, name); buf.putLong(o + 8, flags); buf.putLong(o + 16, addr); buf.putLong(o + 24, off); buf.putLong(o + 32, size)
        }
        sh(1, 1, 0, 0, strOff.toLong(), shstr.size.toLong())
        sh(2, 11, 6, 0x401000, 0x1000, 0x20)
        return buf.array()
    }

    @Test fun parsesElf64() {
        val r = inspect(elf64(), "elf")
        assertEquals("64-bit", r.field("Class"))
        assertEquals("x86-64", r.field("Machine"))
        assertEquals("executable", r.field("Type"))
        assertEquals("0x401000", r.field("Entry point"))
        assertEquals(listOf("(null)", ".shstrtab", ".text"), r.sections.map { it.name })
        assertEquals("AX", r.sections[2].flags)
    }

    @Test fun truncatedElfSectionTableWarnsInsteadOfCrashing() {
        val b = elf64().copyOf(70)
        assertTrue(inspect(b, "elf").warnings.isNotEmpty())
    }

    @Test fun parsesPe() {
        val b = ByteArray(0x200)
        val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        b[0] = 'M'.code.toByte(); b[1] = 'Z'.code.toByte(); buf.putInt(0x3C, 0x80)
        buf.putInt(0x80, 0x00004550); buf.putShort(0x84, 0x8664.toShort()); buf.putShort(0x86, 1)
        buf.putShort(0x94, 112.toShort()); buf.putShort(0x96, 0x2022.toShort())
        val opt = 0x80 + 24
        buf.putShort(opt, 0x20b.toShort()); buf.putInt(opt + 16, 0x1000); buf.putShort(opt + 68, 3)
        val sec = opt + 112
        ".text".toByteArray().copyInto(b, sec)
        buf.putInt(sec + 12, 0x1000); buf.putInt(sec + 16, 0x200); buf.putInt(sec + 20, 0x400); buf.putInt(sec + 36, 0x60000020)
        val r = inspect(b, "pe")
        assertEquals("x86-64", r.field("Machine"))
        assertEquals("DLL", r.field("Kind"))
        assertEquals("PE32+ (64-bit)", r.field("Format"))
        assertEquals("Windows console", r.field("Subsystem"))
        assertEquals(".text", r.sections.single().name)
        assertEquals(0x400L, r.sections.single().fileOffset)
    }

    @Test fun peWithBadOffsetIsReportedMalformed() {
        val b = ByteArray(64); b[0] = 'M'.code.toByte(); b[1] = 'Z'.code.toByte(); b[0x3C] = 0x7F
        assertTrue(inspect(b, "pe").warnings.single().contains("outside"))
    }

    @Test fun parsesJavaClassVersion() {
        val b = byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte(), 0, 0, 0, 52, 0, 10)
        val r = inspect(b, "class")
        assertEquals("Java 8", r.field("Compiled for"))
        assertEquals("9", r.field("Constant pool entries"))
    }

    @Test fun parsesWasmSections() {
        val b = byteArrayOf(0, 'a'.code.toByte(), 's'.code.toByte(), 'm'.code.toByte(), 1, 0, 0, 0, 1, 2, 0, 0, 10, 1, 0)
        val r = inspect(b, "wasm")
        assertEquals("1", r.field("Version"))
        assertEquals(listOf("type", "code"), r.sections.map { it.name })
    }

    @Test fun unknownIdReturnsNull() {
        assertNull(ExecutableInspector.inspect(SafeByteReader(InMemoryByteSource(ByteArray(8))), "png"))
        assertNotNull(inspect(ByteArray(112).also { "dex\n035\u0000".toByteArray().copyInto(it) }, "dex"))
    }
}
