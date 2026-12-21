@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)

package com.universalfileviewer.features.files

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.universalfileviewer.ui.components.glass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal fun target(dir: File, name: String): File {
    require(name.isNotBlank() && name != "." && name != ".." && '/' !in name) { "That name isn’t allowed" }
    return File(dir, name).also { require(!it.exists()) { "“$name” already exists" } }
}

private fun paste(source: File, dir: File, move: Boolean) {
    require(!(dir.canonicalPath + "/").startsWith(source.canonicalPath + "/")) { "A folder can’t go inside itself" }
    if (move) protect(source) else needSpace(dir, sizeOf(source))
    val to = target(dir, source.name)
    if (move) check(source.renameTo(to)) { "Couldn’t move it" }
    else try {
        check(source.copyRecursively(to)) { "Couldn’t copy it" }
    } catch (e: Exception) {
        to.deleteRecursively() // only the partial copy: it did not exist before
        throw e
    }
}

/** File manager over internal storage. Never overwrites; delete asks first. */
@Composable
fun FilesScreen(onOpen: (Uri) -> Unit) {
    val context = LocalContext.current
    val root = remember { Environment.getExternalStorageDirectory() }
    fun hasAccess() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(hasAccess()) }
    var version by FileTasks.version
    LifecycleResumeEffect(Unit) { granted = hasAccess(); version++; onPauseOrDispose {} }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }

    var path by FileTasks.path
    val dir = File(path)
    var selected by remember { mutableStateOf<File?>(null) }
    var clip by FileTasks.clip
    var naming by remember { mutableStateOf<File?>(null) } // == dir means new folder
    var deleting by remember { mutableStateOf<File?>(null) }
    var message by FileTasks.message
    var busy by FileTasks.busy
    var sort by FileTasks.sort
    var asList by FileTasks.asList
    var contents by remember { mutableStateOf<List<String>?>(null) }
    var sortMenu by remember { mutableStateOf(false) }

    fun perform(action: () -> Unit) = FileTasks.perform(action)

    BackHandler(enabled = path != root.path) { path = dir.parent ?: root.path }
    val loaded by produceState<Pair<String, List<File>>?>(null, path, version, granted, sort) {
        value = path to withContext(Dispatchers.IO) {
            // Read each file's attributes once; sorting would otherwise hit the disk repeatedly.
            class Item(val file: File) {
                val dir = file.isDirectory
                val name = file.name.lowercase()
                val time = if (sort == "Newest") file.lastModified() else 0L
                val length = if (sort == "Largest") file.length() else 0L
            }
            val by: Comparator<Item> = when (sort) {
                "Newest" -> compareByDescending { it.time }
                "Largest" -> compareByDescending { it.length }
                "Type" -> compareBy<Item> { it.file.extension.lowercase() }.thenBy { it.name }
                else -> compareBy { it.name }
            }
            File(path).listFiles()?.filter { !it.isHidden }?.map { Item(it) }
                ?.sortedWith(compareBy<Item> { !it.dir }.then(by))?.map { it.file } ?: emptyList()
        }
    }
    val files = loaded?.takeIf { it.first == path }?.second
    val restricted = Build.VERSION.SDK_INT >= 30 && Regex("/Android/(data|obb)(/|$)").containsMatchIn(path)

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Files", style = MaterialTheme.typography.headlineMedium)
        val storage by produceState(0L to 0L, version) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val stats = context.getSystemService(android.app.usage.StorageStatsManager::class.java)
                    val id = android.os.storage.StorageManager.UUID_DEFAULT
                    stats.getTotalBytes(id) to stats.getFreeBytes(id)
                }.getOrElse { root.totalSpace to root.usableSpace }
            }
        }
        val (total, free) = storage
        fun size(bytes: Long) = android.text.format.Formatter.formatFileSize(context, bytes)
        Column(Modifier.fillMaxWidth().glass(20).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${size(total - free)} used of ${size(total)}", style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(
                progress = { if (total > 0) (total - free).toFloat() / total else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            Text("${size(free)} remaining", style = MaterialTheme.typography.labelMedium)
        }
        Text("Internal storage" + path.removePrefix(root.path), style = MaterialTheme.typography.labelMedium)
        if (!granted) {
            Button({
                if (Build.VERSION.SDK_INT >= 30) context.startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")))
                else ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }) { Text("Allow file access") }
            return@Column
        }
        Row(Modifier.fillMaxWidth().glass(20).padding(horizontal = 4.dp)) {
            TextButton({ naming = dir }) { Text("+ Folder") }
            Box {
                TextButton({ sortMenu = true }) { Text("Sort: $sort") }
                DropdownMenu(sortMenu, { sortMenu = false }) {
                    for (o in listOf("Name", "Newest", "Largest", "Type"))
                        DropdownMenuItem({ Text(o) }, { sort = o; sortMenu = false })
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton({ asList = !asList }) { Text(if (asList) "Grid" else "List") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (restricted) Text("Android blocks other apps from reading Android/data and Android/obb, even with all files access.", Modifier.glass(20).padding(16.dp))
        else if (files?.isEmpty() == true) Text("No visible files here.")
        if (files == null) Spacer(Modifier.weight(1f))
        else LazyVerticalGrid(
            state = FileTasks.scrolls.getOrPut(path) { LazyGridState() },
            columns = if (asList) GridCells.Fixed(1) else GridCells.Adaptive(100.dp),
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(files, key = { it.path }) { f ->
                val icon = if (f.isDirectory) "📁" else when (f.extension.lowercase()) {
                    "jpg", "jpeg", "png", "gif", "webp" -> "🖼️"
                    "mp4", "mkv", "webm", "mov" -> "🎬"
                    "mp3", "wav", "flac", "ogg", "m4a" -> "🎵"
                    "zip", "rar", "7z", "tar", "gz", "tgz", "tz", "bz2", "xz" -> "🗜️"
                    "apk" -> "📦"
                    else -> "📄"
                }
                val cell = Modifier.animateItemPlacement().fillMaxWidth().glass(18).combinedClickable(
                    onClick = { if (f.isDirectory) path = f.path else onOpen(Uri.fromFile(f)) },
                    onLongClick = { selected = f },
                )
                if (asList) Row(cell.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(icon)
                    Text(f.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("⋮", Modifier.clickable { selected = f }.padding(horizontal = 8.dp))
                } else Column(cell.height(112.dp).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(icon, fontSize = 36.sp)
                    Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        clip?.let { (file, move) ->
            Row(Modifier.fillMaxWidth().glass(24).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(file.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton({ clip = null }) { Text("Cancel") }
                TextButton({ perform { paste(file, dir, move) }; clip = null }, enabled = !busy) { Text(if (move) "Move here" else "Paste here") }
            }
        }
    }

    selected?.let { f ->
        fun pick(action: () -> Unit) { selected = null; action() }
        val actions = buildList<Pair<String, () -> Unit>> {
            add("Open" to { if (f.isDirectory) path = f.path else onOpen(Uri.fromFile(f)) })
            if (f.isFile) {
                add("Open with another app" to { message = runCatching { sendOut(context, f, false) }.exceptionOrNull()?.message })
                add("Share" to { message = runCatching { sendOut(context, f, true) }.exceptionOrNull()?.message })
            }
            add("Copy" to { clip = f to false })
            add("Move" to { clip = f to true })
            add("Rename" to { naming = f })
            add("Compress to ZIP" to { perform { compress(f) } })
            if (f.isFile && f.extension.lowercase() in ARCHIVE_EXTENSIONS) {
                add("Show contents" to { perform { contents = entries(f) } })
                add("Extract here" to { perform { extract(f) } })
            }
            add("Delete" to { deleting = f })
        }
        ModalBottomSheet({ selected = null }, containerColor = Color(0xE61B2A26)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(f.name, style = MaterialTheme.typography.titleMedium)
                for ((label, action) in actions) Text(label, Modifier.fillMaxWidth().glass(16).clickable { pick(action) }.padding(14.dp))
            }
        }
    }
    contents?.let { list ->
        AlertDialog(
            onDismissRequest = { contents = null },
            title = { Text("Contents (up to 500)") },
            text = { Text(list.joinToString("\n"), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton({ contents = null }) { Text("Close") } },
        )
    }
    naming?.let { f ->
        val creating = f == dir
        var name by remember(f) { mutableStateOf(if (creating) "" else f.name) }
        AlertDialog(
            onDismissRequest = { naming = null },
            title = { Text(if (creating) "New folder" else "Rename") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton({
                    val typed = name.trim()
                    perform {
                        if (!creating) protect(f)
                        if (creating) check(target(f, typed).mkdir()) { "Couldn’t create the folder" }
                        else check(f.renameTo(target(f.parentFile!!, typed))) { "Couldn’t rename it" }
                    }
                    naming = null
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ naming = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { f ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete “${f.name}”?") },
            text = { Text(if (f.isDirectory) "The folder and everything in it, including hidden files, will be permanently deleted." else "This permanently deletes the file.") },
            confirmButton = { TextButton({ perform { protect(f); check(f.deleteRecursively()) { "Some items couldn’t be deleted" } }; deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
        )
    }
}
