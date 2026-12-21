package com.universalfileviewer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.universalfileviewer.data.settings.ThemeMode

/** Colours for syntax tokens, hex highlighting and structured-data trees. */
@Immutable
class CodeColors(
    val plain: Color, val keyword: Color, val string: Color, val comment: Color, val number: Color,
    val tag: Color, val attribute: Color, val inserted: Color, val deleted: Color, val hunk: Color, val meta: Color,
    val gutter: Color, val matchBackground: Color, val currentMatchBackground: Color,
    val warning: Color, val success: Color,
)

private val DarkCode = CodeColors(
    plain = Color(0xFFD6DEE8), keyword = Color(0xFFFF7B9C), string = Color(0xFF9BE08C), comment = Color(0xFF7F8B9B),
    number = Color(0xFFF2B66D), tag = Color(0xFF6CB6FF), attribute = Color(0xFFC9A6FF), inserted = Color(0xFF6EE7A3),
    deleted = Color(0xFFFF8A8A), hunk = Color(0xFF6CB6FF), meta = Color(0xFFC9A6FF),
    gutter = Color(0xFF6B7686), matchBackground = Color(0x66E3A008), currentMatchBackground = Color(0xCCF2B66D),
    warning = Amber, success = Color(0xFF6EE7A3),
)

val LocalCodeColors = staticCompositionLocalOf { DarkCode }

object AppTheme {
    val code: CodeColors
        @Composable @ReadOnlyComposable get() = LocalCodeColors.current
}

@Composable
fun UniversalFileViewerTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    // Glass design is dark only.
    val colors = darkColorScheme(
        primary = Color(0xFFB9E4CF), onPrimary = Color(0xFF10261D),
        secondaryContainer = Color(0x40FFFFFF), background = Color(0xFF101A18),
        surface = Color(0xFF14211E), surfaceVariant = Color(0x22FFFFFF),
        surfaceContainer = Color(0xCC1B2A26), outline = Color(0x55FFFFFF),
    )
    CompositionLocalProvider(LocalCodeColors provides DarkCode) {
        MaterialTheme(colorScheme = colors, typography = Typography, content = content)
    }
}
