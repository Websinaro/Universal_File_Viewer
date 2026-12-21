@file:OptIn(ExperimentalMaterial3Api::class)

package com.universalfileviewer.ui.navigation

import androidx.compose.material.icons.filled.Build
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.unit.dp
import com.universalfileviewer.ui.components.glass
import com.universalfileviewer.ui.components.spatialBackground
import com.universalfileviewer.features.files.FilesScreen
import com.universalfileviewer.features.files.ToolsScreen
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalfileviewer.data.fileaccess.OpenDocumentReadOnly
import com.universalfileviewer.features.MainViewModel
import com.universalfileviewer.features.OpenState
import com.universalfileviewer.features.Tab
import com.universalfileviewer.features.browser.BrowseScreen
import com.universalfileviewer.features.preview.PreviewScreen
import com.universalfileviewer.features.recent.RecentScreen
import com.universalfileviewer.features.settings.SettingsScreen
import com.universalfileviewer.ui.components.LoadingBox

private class NavItem(val tab: Tab, val label: String, val icon: ImageVector)

private val NAV_ITEMS = listOf(
    NavItem(Tab.TOOLS, "Tools", Icons.Filled.Build),
    NavItem(Tab.BROWSE, "Open", Icons.Filled.Add),
    NavItem(Tab.RECENT, "Recent", Icons.AutoMirrored.Filled.List),
    NavItem(Tab.SETTINGS, "Settings", Icons.Filled.Settings),
)

@Composable
fun AppRoot(vm: MainViewModel) {
    val settings = vm.settings.collectAsStateWithLifecycle().value
    val recents = vm.recents.collectAsStateWithLifecycle().value

    val picker = rememberLauncherForActivityResult(OpenDocumentReadOnly()) { uri: Uri? ->
        if (uri != null) vm.open(uri, fromPicker = true)
    }
    val launchPicker: (Array<String>) -> Unit = { picker.launch(it) }

    // Preview workspace replaces the shell while a file is open.
    Crossfade(targetState = vm.session, animationSpec = tween(220), label = "workspace") { session ->
        if (session != null) {
            PreviewScreen(session, settings, onClose = vm::closePreview)
        } else {
            Shell(vm, settings, recents, launchPicker)
        }
    }

    when (val s = vm.openState) {
        is OpenState.Loading -> Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(enabled = true, onClick = {}),
            contentAlignment = Alignment.Center,
        ) { LoadingBox("Opening and analysing…", Modifier) }
        is OpenState.Failed -> {
            val inRecents = recents.any { it.uri == s.uri }
            AlertDialog(
                onDismissRequest = vm::dismissError,
                title = { Text("Could not open file") },
                text = { Text(s.message) },
                confirmButton = { TextButton(onClick = vm::dismissError) { Text("OK") } },
                dismissButton = if (inRecents) {
                    { TextButton(onClick = { vm.forgetRecent(s.uri); vm.dismissError() }) { Text("Remove from recent") } }
                } else null,
            )
        }
        OpenState.Idle -> {}
    }
}

@Composable
private fun Shell(
    vm: MainViewModel,
    settings: com.universalfileviewer.data.settings.AppSettings,
    recents: List<com.universalfileviewer.data.recent.RecentFile>,
    launchPicker: (Array<String>) -> Unit,
) {
    val inTools = vm.tab != Tab.HOME
    BackHandler(enabled = inTools) { vm.tab = Tab.HOME }
    val items = if (inTools) NAV_ITEMS else listOf(NavItem(Tab.HOME, "Files", Icons.Filled.Home), NavItem(Tab.TOOLS, "Tools", Icons.Filled.Build))

    Scaffold(
        modifier = Modifier.spatialBackground(),
        containerColor = Color.Transparent,
        contentColor = Color.White,
        bottomBar = {
            NavigationBar(
                modifier = Modifier.navigationBarsPadding().padding(12.dp).glass(32),
                containerColor = Color.Transparent,
                windowInsets = WindowInsets(0),
            ) {
                for (item in items) {
                    NavigationBarItem(
                        selected = vm.tab == item.tab,
                        onClick = { vm.tab = item.tab },
                        icon = { Icon(item.icon, contentDescription = null) },
                        label = { Text(item.label) },
                    )
                }
            }
        },
    ) { padding ->
        Crossfade(targetState = vm.tab, animationSpec = tween(160), modifier = Modifier.padding(padding), label = "tab") { tab ->
            when (tab) {
                Tab.HOME -> FilesScreen { vm.forceHex = false; vm.open(it, fromPicker = false) }
                Tab.TOOLS -> ToolsScreen { hex, types -> vm.forceHex = hex; launchPicker(types) }
                Tab.BROWSE -> BrowseScreen(onPick = { vm.forceHex = false; launchPicker(it) })
                Tab.RECENT -> RecentScreen(
                    recents = recents,
                    onOpen = { vm.open(Uri.parse(it.uri), fromPicker = false) },
                    onForget = { vm.forgetRecent(it.uri) },
                    onClearAll = vm::clearRecents,
                )
                Tab.SETTINGS -> SettingsScreen(
                    settings = settings,
                    recentCount = recents.size,
                    onChange = vm::updateSettings,
                    onClearRecents = vm::clearRecents,
                )
            }
        }
    }
}
