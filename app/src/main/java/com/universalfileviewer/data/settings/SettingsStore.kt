package com.universalfileviewer.data.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val hexBytesPerRow: Int = 8,
    val textFontSizeSp: Int = 13,
    val wordWrap: Boolean = false,
    val showLineNumbers: Boolean = true,
    val maxRecentFiles: Int = 30,
) {
    companion object {
        val HEX_ROW_CHOICES = listOf(4, 8, 16, 32)
        const val MIN_FONT_SP = 9
        const val MAX_FONT_SP = 22
        val RECENT_CHOICES = listOf(10, 30, 50, 100)
    }
}

/** App preferences in SharedPreferences. Contains no file content and no file names. */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = state.asStateFlow()

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = sanitize(transform(state.value))
        state.value = next
        prefs.edit()
            .putString(K_THEME, next.themeMode.name)
            .putBoolean(K_DYNAMIC, next.dynamicColor)
            .putInt(K_HEX, next.hexBytesPerRow)
            .putInt(K_FONT, next.textFontSizeSp)
            .putBoolean(K_WRAP, next.wordWrap)
            .putBoolean(K_LINES, next.showLineNumbers)
            .putInt(K_RECENTS, next.maxRecentFiles)
            .apply()
    }

    private fun load(): AppSettings {
        val d = AppSettings()
        return sanitize(
            AppSettings(
                themeMode = runCatching { ThemeMode.valueOf(prefs.getString(K_THEME, null) ?: "") }.getOrDefault(d.themeMode),
                dynamicColor = prefs.getBoolean(K_DYNAMIC, d.dynamicColor),
                hexBytesPerRow = prefs.getInt(K_HEX, d.hexBytesPerRow),
                textFontSizeSp = prefs.getInt(K_FONT, d.textFontSizeSp),
                wordWrap = prefs.getBoolean(K_WRAP, d.wordWrap),
                showLineNumbers = prefs.getBoolean(K_LINES, d.showLineNumbers),
                maxRecentFiles = prefs.getInt(K_RECENTS, d.maxRecentFiles),
            )
        )
    }

    private fun sanitize(s: AppSettings) = s.copy(
        hexBytesPerRow = if (s.hexBytesPerRow in AppSettings.HEX_ROW_CHOICES) s.hexBytesPerRow else 8,
        textFontSizeSp = s.textFontSizeSp.coerceIn(AppSettings.MIN_FONT_SP, AppSettings.MAX_FONT_SP),
        maxRecentFiles = s.maxRecentFiles.coerceIn(1, 200),
    )

    private companion object {
        const val K_THEME = "theme"; const val K_DYNAMIC = "dynamic"; const val K_HEX = "hexBytes"
        const val K_FONT = "fontSp"; const val K_WRAP = "wrap"; const val K_LINES = "lineNumbers"; const val K_RECENTS = "maxRecents"
    }
}
