@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.universalfileviewer.features.preview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*

private const val MAX_BYTES = 20L * 1024 * 1024
private const val MAX_DRAWN = 12_000

@Composable
fun ModelViewer(session: PreviewSession, modifier: Modifier = Modifier) {
    val result by produceState<Result<Mesh>?>(null, session) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val size = session.reader.size.also { require(it <= MAX_BYTES) { "3D preview is limited to 20 MB" } }.toInt()
                val bytes = ByteArray(size)
                var at = 0
                while (at < size) {
                    val part = session.reader.readRange(at.toLong(), min(65536, size - at))
                    require(part.isNotEmpty()) { "File ended early" }
                    part.copyInto(bytes, at); at += part.size
                }
                parseModel(session.info.detectedFormat.id, bytes)
            }
        }
    }
    val mesh = result?.getOrNull()
    if (mesh == null) {
        Box(modifier.fillMaxSize().padding(24.dp)) {
            Text(result?.exceptionOrNull()?.let { "Can’t render this model: ${it.message}. The Hex tab still works." } ?: "Loading model…")
        }
        return
    }
    val v = mesh.v
    val lo = remember(mesh) { FloatArray(3) { a -> (a until v.size step 3).minOf { v[it] } } }
    val hi = remember(mesh) { FloatArray(3) { a -> (a until v.size step 3).maxOf { v[it] } } }
    var yaw by remember { mutableFloatStateOf(0.6f) }
    var pitch by remember { mutableFloatStateOf(0.4f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var wire by remember { mutableStateOf(false) }
    val tris = v.size / 9
    val step = (tris + MAX_DRAWN - 1) / MAX_DRAWN
    Column(modifier.fillMaxSize().padding(12.dp)) {
        Text("$tris triangles · " + (0..2).joinToString(" × ") { "%.2f".format(hi[it] - lo[it]) })
        if (step > 1) Text("Simplified: every ${step}th triangle drawn, so gaps may show")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(wire, { wire = !wire }, { Text("Wireframe") })
            TextButton({ yaw = 0.6f; pitch = 0.4f; zoom = 1f }) { Text("Reset view") }
        }
        Canvas(Modifier.weight(1f).fillMaxWidth().clipToBounds().pointerInput(Unit) {
            detectTransformGestures { _, pan, z, _ ->
                yaw += pan.x * 0.01f; pitch += pan.y * 0.01f
                zoom = (zoom * z).coerceIn(0.2f, 10f)
            }
        }) {
            val span = max((0..2).maxOf { hi[it] - lo[it] }, 1e-6f)
            val k = size.minDimension * 0.6f * zoom / span
            val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
            val faces = (0 until tris step step).map { t ->
                val p = FloatArray(9)
                for (i in 0..2) {
                    val o = t * 9 + i * 3
                    val x = v[o] - (lo[0] + hi[0]) / 2
                    val y = v[o + 1] - (lo[1] + hi[1]) / 2
                    val z = v[o + 2] - (lo[2] + hi[2]) / 2
                    val rz = -x * sy + z * cy
                    p[i * 3] = size.width / 2 + (x * cy + z * sy) * k
                    p[i * 3 + 1] = size.height / 2 - (y * cp - rz * sp) * k
                    p[i * 3 + 2] = (y * sp + rz * cp) * k
                }
                p
            }.sortedBy { it[2] + it[5] + it[8] }
            val path = Path()
            for (p in faces) {
                path.rewind()
                path.moveTo(p[0], p[1]); path.lineTo(p[3], p[4]); path.lineTo(p[6], p[7]); path.close()
                if (wire) drawPath(path, Color(0xFFB9E4CF), style = Stroke(1f))
                else {
                    val ax = p[3] - p[0]; val ay = p[4] - p[1]; val az = p[5] - p[2]
                    val bx = p[6] - p[0]; val dy = p[7] - p[1]; val bz = p[8] - p[2]
                    val nz = ax * dy - ay * bx
                    val len = sqrt((ay * bz - az * dy).pow(2) + (az * bx - ax * bz).pow(2) + nz * nz)
                    val light = 0.25f + 0.75f * if (len > 0) abs(nz) / len else 0f
                    drawPath(path, Color(0.72f * light, 0.89f * light, 0.81f * light))
                }
            }
        }
    }
}
