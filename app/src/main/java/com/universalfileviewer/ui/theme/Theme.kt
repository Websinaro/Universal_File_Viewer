package com.universalfileviewer.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.universalfileviewer.data.settings.ThemeMode

private val DarkColors = darkColorScheme(
    primary = Teal80, onPrimary = Teal10,
    primaryContainer = Color(0xFF0B3D38), onPrimaryContainer = Teal90,
    secondary = Slate300, onSecondary = Slate950,
    secondaryContainer = Slate800, onSecondaryContainer = Slate100,
    tertiary = Amber, onTertiary = Color(0xFF241A00),
    background = Slate950, onBackground = Slate100,
    surface = Slate900, onSurface = Slate100,
    surfaceVariant = Slate850, onSurfaceVariant = Slate300,
    surfaceContainer = Slate850, surfaceContainerHigh = Slate800, surfaceContainerHighest = Slate700,
    outline = Slate400, outlineVariant = Slate700,
    error = Red80, onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
)

private val LightColors = lightColorScheme(
    primary = Teal40, onPrimary = Color.White,
    primaryContainer = Teal90, onPrimaryContainer = Teal10,
    secondary = Slate700, onSecondary = Color.White,
    secondaryContainer = Slate100, onSecondaryContainer = Slate950,
    tertiary = Color(0xFF8A5A00), onTertiary = Color.White,
    background = Slate50, onBackground = Slate950,
    surface = Color.White, onSurface = Slate950,
    surfaceVariant = Slate100, onSurfaceVariant = Slate700,
    surfaceContainer = Slate100, surfaceContainerHigh = Slate200, surfaceContainerHighest = Slate200,
    outline = Slate400, outlineVariant = Slate200,
    error = Red40, onError = Color.White,
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
)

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
private val LightCode = CodeColors(
    plain = Color(0xFF1F2937), keyword = Color(0xFFC2185B), string = Color(0xFF1B7F3B), comment = Color(0xFF6B7684),
    number = Color(0xFF9A5B00), tag = Color(0xFF0B63C5), attribute = Color(0xFF7A3FC4), inserted = Color(0xFF137A3E),
    deleted = Color(0xFFB3261E), hunk = Color(0xFF0B63C5), meta = Color(0xFF7A3FC4),
    gutter = Color(0xFF8A94A3), matchBackground = Color(0x66FFD54F), currentMatchBackground = Color(0xCCFFB300),
    warning = Color(0xFF8A5A00), success = Color(0xFF137A3E),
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
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val ctx = LocalContext.current
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        dark -> DarkColors
        else -> LightColors
    }
    CompositionLocalProvider(LocalCodeColors provides (if (dark) DarkCode else LightCode)) {
        MaterialTheme(colorScheme = colors, typography = Typography, content = content)
    }
}
