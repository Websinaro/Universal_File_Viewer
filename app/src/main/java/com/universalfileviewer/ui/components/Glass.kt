package com.universalfileviewer.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*

private val GlassFill = Brush.linearGradient(listOf(Color(0x33FFFFFF), Color(0x12FFFFFF)))
private val GlassEdge = Brush.linearGradient(listOf(Color(0x66FFFFFF), Color(0x14FFFFFF)))

fun Modifier.glass(radius: Int = 24): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    return clip(shape).background(GlassFill).border(1.dp, GlassEdge, shape)
}

/** Soft colour pools behind the glass. Gradients are rebuilt only when the size changes. */
fun Modifier.spatialBackground(): Modifier = background(Color(0xFF101A18)).drawWithCache {
    val orbs = listOf(
        Triple(Color(0xAA2F6B5A), 0f, 0.1f), Triple(Color(0x88B9703F), 1f, 0.65f), Triple(Color(0x555F7F9C), 0.2f, 1f),
    ).map { (color, x, y) ->
        val center = Offset(size.width * x, size.height * y)
        center to Brush.radialGradient(listOf(color, Color.Transparent), center, size.width.coerceAtLeast(1f))
    }
    onDrawBehind { for ((center, brush) in orbs) drawCircle(brush, size.width, center) }
}
