package com.universalfileviewer.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*

fun Modifier.glass(radius: Int = 24): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    return clip(shape)
        .background(Brush.linearGradient(listOf(Color(0x33FFFFFF), Color(0x12FFFFFF))))
        .border(1.dp, Brush.linearGradient(listOf(Color(0x66FFFFFF), Color(0x14FFFFFF))), shape)
}

/** Soft colour pools behind the glass, giving depth. */
fun Modifier.spatialBackground(): Modifier = background(Color(0xFF101A18)).drawBehind {
    fun orb(c: Color, x: Float, y: Float) {
        val o = Offset(size.width * x, size.height * y)
        drawCircle(Brush.radialGradient(listOf(c, Color.Transparent), o, size.width), size.width, o)
    }
    orb(Color(0xAA2F6B5A), 0f, 0.1f); orb(Color(0x88B9703F), 1f, 0.65f); orb(Color(0x555F7F9C), 0.2f, 1f)
}
