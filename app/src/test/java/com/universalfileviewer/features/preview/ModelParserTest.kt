package com.universalfileviewer.features.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ModelParserTest {
    private fun binaryStl(x: Float = 1f, extra: Int = 0): ByteArray {
        val b = ByteBuffer.allocate(134 + extra).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(80, 1)
        b.putFloat(96, x)
        return b.array()
    }

    private fun parse(id: String, text: String) = parseModel(id, text.toByteArray())

    @Test fun binaryStlReadsOneTriangle() {
        val v = parseModel("stl", binaryStl()).v
        assertEquals(9, v.size)
        assertEquals(1f, v[0], 0f)
    }

    @Test fun binaryStlAllowsTrailingBytes() =
        assertEquals(9, parseModel("stl", binaryStl(extra = 4)).v.size)

    @Test fun asciiStlReadsVertices() =
        assertEquals(9, parse("stl", "solid a\nvertex 0 0 0\nvertex 1 0 0\nvertex 0 1 0\nendsolid").v.size)

    @Test fun objSplitsQuadIntoTwoTriangles() =
        assertEquals(18, parse("obj", "v 0 0 0\nv 1 0 0\nv 1 1 0\nv 0 1 0\nf 1 2 3 4").v.size)

    @Test fun objAcceptsNegativeAndSlashIndices() =
        assertEquals(9, parse("obj", "v 0 0 0\nv 1 0 0\nv 0 1 0\nf -3/1 -2/2 -1/3").v.size)

    @Test fun objRejectsBadIndex() {
        assertThrows(IndexOutOfBoundsException::class.java) { parse("obj", "v 0 0 0\nf 1 2 3") }
    }

    @Test fun rejectsEmptyModel() {
        assertThrows(IllegalArgumentException::class.java) { parse("obj", "# nothing") }
    }

    @Test fun rejectsNonFiniteCoordinates() {
        assertThrows(IllegalArgumentException::class.java) { parseModel("stl", binaryStl(Float.NaN)) }
    }
}
