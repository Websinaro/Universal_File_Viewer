package com.universalfileviewer.features.preview

import android.opengl.Matrix
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Triangle soup: 9 floats per triangle. */
class Mesh(val v: FloatArray)

private const val MAX_FLOATS = 3_000_000

private class Floats {
    var a = FloatArray(9000); var n = 0
    fun add(x: Float, y: Float, z: Float) {
        require(x.isFinite() && y.isFinite() && z.isFinite()) { "Model has invalid coordinates" }
        require(n < MAX_FLOATS) { "Model is too large to render" }
        if (n + 3 > a.size) a = a.copyOf(a.size * 2)
        a[n++] = x; a[n++] = y; a[n++] = z
    }
    fun mesh(): Mesh { require(n >= 9) { "No triangles found" }; return Mesh(a.copyOf(n - n % 9)) }
}

fun parseModel(id: String, b: ByteArray): Mesh = when (id) {
    "stl" -> stl(b)
    "obj" -> obj(b)
    else -> glb(b)
}

private fun le(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)

private fun stl(b: ByteArray): Mesh {
    val out = Floats()
    val d = le(b)
    val count = if (b.size >= 84) d.getInt(80) else -1
    val exact = 84L + count * 50L == b.size.toLong()
    val padded = 84L + count * 50L < b.size && !String(b, 0, 5).equals("solid", ignoreCase = true)
    if (count > 0 && (exact || padded)) {
        for (t in 0 until count) for (k in 0..2) {
            val p = 96 + t * 50 + k * 12
            out.add(d.getFloat(p), d.getFloat(p + 4), d.getFloat(p + 8))
        }
    } else String(b).lineSequence().map { it.trim().split(Regex("\\s+")) }
        .filter { it[0] == "vertex" }.forEach { out.add(it[1].toFloat(), it[2].toFloat(), it[3].toFloat()) }
    return out.mesh()
}

private fun obj(b: ByteArray): Mesh {
    val pts = ArrayList<FloatArray>()
    val out = Floats()
    String(b).lineSequence().forEach { line ->
        val p = line.trim().split(Regex("\\s+"))
        if (p[0] == "v") pts.add(floatArrayOf(p[1].toFloat(), p[2].toFloat(), p[3].toFloat()))
        if (p[0] == "f") {
            val f = p.drop(1).map { val i = it.substringBefore('/').toInt(); pts[if (i < 0) pts.size + i else i - 1] }
            for (i in 1 until f.size - 1) for (q in arrayOf(f[0], f[i], f[i + 1])) out.add(q[0], q[1], q[2])
        }
    }
    return out.mesh()
}

private fun glb(b: ByteArray): Mesh {
    val d = le(b)
    val jsonLen = d.getInt(12)
    val j = JSONObject(String(b, 20, jsonLen))
    val bin = 28 + jsonLen
    val out = Floats()
    val nodes = j.getJSONArray("nodes")

    fun reader(index: Int): Pair<Int, (Int, Int) -> Number> {
        val a = j.getJSONArray("accessors").getJSONObject(index)
        val view = j.getJSONArray("bufferViews").getJSONObject(a.getInt("bufferView"))
        val type = a.getInt("componentType")
        val width = when (type) { 5121 -> 1; 5123 -> 2; else -> 4 }
        val stride = view.optInt("byteStride", width * if (a.getString("type") == "VEC3") 3 else 1)
        val start = bin + view.optInt("byteOffset") + a.optInt("byteOffset")
        return a.getInt("count") to { i, c ->
            val p = start + i * stride + c * width
            when (type) { 5121 -> d.get(p).toInt() and 255; 5123 -> d.getShort(p).toInt() and 65535; 5126 -> d.getFloat(p); else -> d.getInt(p) }
        }
    }

    fun visit(n: Int, parent: FloatArray, depth: Int) {
        require(depth < 64) { "Node tree is too deep" }
        val node = nodes.getJSONObject(n)
        fun arr(key: String, vararg def: Float) =
            node.optJSONArray(key)?.let { a -> FloatArray(a.length()) { a.getDouble(it).toFloat() } } ?: def
        var local = arr("matrix")
        if (local.size != 16) {
            val t = arr("translation", 0f, 0f, 0f); val s = arr("scale", 1f, 1f, 1f)
            val (x, y, z, w) = arr("rotation", 0f, 0f, 0f, 1f)
            local = floatArrayOf(
                (1 - 2 * (y * y + z * z)) * s[0], 2 * (x * y + z * w) * s[0], 2 * (x * z - y * w) * s[0], 0f,
                2 * (x * y - z * w) * s[1], (1 - 2 * (x * x + z * z)) * s[1], 2 * (y * z + x * w) * s[1], 0f,
                2 * (x * z + y * w) * s[2], 2 * (y * z - x * w) * s[2], (1 - 2 * (x * x + y * y)) * s[2], 0f,
                t[0], t[1], t[2], 1f,
            )
        }
        val m = FloatArray(16).also { Matrix.multiplyMM(it, 0, parent, 0, local, 0) }
        if (node.has("mesh")) {
            val prims = j.getJSONArray("meshes").getJSONObject(node.getInt("mesh")).getJSONArray("primitives")
            for (k in 0 until prims.length()) {
                val p = prims.getJSONObject(k)
                if (p.optInt("mode", 4) != 4) continue
                val (vc, pos) = reader(p.getJSONObject("attributes").getInt("POSITION"))
                val idx = if (p.has("indices")) reader(p.getInt("indices")) else null
                for (i in 0 until (idx?.first ?: vc)) {
                    val v = idx?.second?.invoke(i, 0)?.toInt() ?: i
                    val x = pos(v, 0).toFloat(); val y = pos(v, 1).toFloat(); val z = pos(v, 2).toFloat()
                    out.add(m[0] * x + m[4] * y + m[8] * z + m[12], m[1] * x + m[5] * y + m[9] * z + m[13], m[2] * x + m[6] * y + m[10] * z + m[14])
                }
            }
        }
        node.optJSONArray("children")?.let { c -> for (i in 0 until c.length()) visit(c.getInt(i), m, depth + 1) }
    }
    val roots = j.getJSONArray("scenes").getJSONObject(j.optInt("scene")).getJSONArray("nodes")
    val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    for (i in 0 until roots.length()) visit(roots.getInt(i), identity, 0)
    return out.mesh()
}
