package com.universalfileviewer.features.files

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.universalfileviewer.ui.components.glass

@Composable
fun ToolsScreen(onTool: (hex: Boolean, types: Array<String>) -> Unit) {
    val tools = listOf(
        "Hex viewer" to arrayOf("*/*"),
        "APK inspector" to arrayOf("application/vnd.android.package-archive"),
        "Archive browser" to arrayOf("application/zip", "application/x-tar", "application/gzip"),
        "Text & code" to arrayOf("text/*", "application/json"),
    )
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Tools", style = MaterialTheme.typography.headlineMedium)
        tools.forEachIndexed { i, (name, types) ->
            Text(name, Modifier.fillMaxWidth().glass().clickable { onTool(i == 0, types) }.padding(24.dp),
                style = MaterialTheme.typography.titleMedium)
        }
    }
}
