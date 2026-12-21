@file:OptIn(ExperimentalMaterial3Api::class)

package com.universalfileviewer.features.settings

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.universalfileviewer.data.settings.AppSettings
import com.universalfileviewer.data.settings.ThemeMode
import com.universalfileviewer.ui.components.KeyValueRow
import com.universalfileviewer.ui.components.SectionCard
import com.universalfileviewer.ui.theme.AppTheme
import com.universalfileviewer.ui.theme.MonoFamily

@Composable
fun SettingsScreen(
    settings: AppSettings,
    recentCount: Int,
    onChange: ((AppSettings) -> AppSettings) -> Unit,
    onClearRecents: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val version = remember { appVersion(context) }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)

        SectionCard("Appearance") {
            Text("Theme", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((mode, label) in listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark")) {
                    FilterChip(selected = settings.themeMode == mode, onClick = { onChange { it.copy(themeMode = mode) } }, label = { Text(label) })
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SwitchRow("Use system colours", "Match your wallpaper (Android 12+)", settings.dynamicColor) { v -> onChange { it.copy(dynamicColor = v) } }
            }
        }

        SectionCard("Text and code") {
            Text("Font size: ${settings.textFontSizeSp} sp", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = settings.textFontSizeSp.toFloat(),
                onValueChange = { v -> onChange { it.copy(textFontSizeSp = v.toInt()) } },
                valueRange = AppSettings.MIN_FONT_SP.toFloat()..AppSettings.MAX_FONT_SP.toFloat(),
                steps = AppSettings.MAX_FONT_SP - AppSettings.MIN_FONT_SP - 1,
            )
            Text(
                "fun main() { println(\"Hello, 0xCAFE\") }",
                style = TextStyle(fontFamily = MonoFamily, fontSize = settings.textFontSizeSp.sp, color = AppTheme.code.plain),
            )
            SwitchRow("Word wrap", "Wrap long lines instead of scrolling sideways", settings.wordWrap) { v -> onChange { it.copy(wordWrap = v) } }
            SwitchRow("Line numbers", "Show the line number gutter", settings.showLineNumbers) { v -> onChange { it.copy(showLineNumbers = v) } }
        }

        SectionCard("Hex view") {
            Text("Bytes per row", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (n in AppSettings.HEX_ROW_CHOICES) {
                    FilterChip(selected = settings.hexBytesPerRow == n, onClick = { onChange { it.copy(hexBytesPerRow = n) } }, label = { Text("$n") })
                }
            }
            Text("Wider rows scroll sideways on narrow screens. You can also change this inside the hex view.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionCard("Recent files") {
            Text("Remember up to", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (n in AppSettings.RECENT_CHOICES) {
                    FilterChip(selected = settings.maxRecentFiles == n, onClick = { onChange { it.copy(maxRecentFiles = n) } }, label = { Text("$n") })
                }
            }
            OutlinedButton(onClick = onClearRecents, enabled = recentCount > 0) { Text("Clear recent files ($recentCount)") }
        }

        SectionCard("About") {
            KeyValueRow("Version", version)
            KeyValueRow("Access", "Read-only. No storage, network or install permissions.")
            KeyValueRow("Privacy", "Works fully offline. File contents are never sent anywhere.")
        }
        Text("Websinaro Product", Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally).padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun appVersion(context: Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
} catch (e: Exception) {
    "unknown"
}
