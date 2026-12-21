package com.universalfileviewer.features.files

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract as D
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import com.universalfileviewer.ui.components.glass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Entry(val id: String, val name: String, val dir: Boolean, val size: Long)

private fun list(c: Context, tree: Uri, id: String): List<Entry> = buildList {
    val cols = arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_MIME_TYPE, D.Document.COLUMN_SIZE)
    c.contentResolver.query(D.buildChildDocumentsUriUsingTree(tree, id), cols, null, null, null)?.use {
        while (it.moveToNext()) {
            val name = it.getString(1) ?: continue
            if (!name.startsWith(".")) add(Entry(it.getString(0), name, it.getString(2) == D.Document.MIME_TYPE_DIR, it.getLong(3)))
        }
    }
}.sortedWith(compareBy<Entry> { !it.dir }.thenBy { it.name.lowercase() })

/** Read-only file manager over one folder the user grants. */
@Composable
fun FilesScreen(onOpen: (Uri) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("files", Context.MODE_PRIVATE) }
    var root by remember { mutableStateOf(prefs.getString("root", null)) }
    var stack by remember(root) { mutableStateOf(emptyList<String>()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u ->
        if (u != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            prefs.edit().putString("root", u.toString()).apply()
            root = u.toString()
        }
    }
    BackHandler(enabled = stack.isNotEmpty()) { stack = stack.dropLast(1) }
    val tree = root?.let(Uri::parse)
    val result by produceState<Result<List<Entry>>?>(null, root, stack) {
        value = null
        if (tree != null) value = withContext(Dispatchers.IO) {
            runCatching { list(context, tree, stack.lastOrNull() ?: D.getTreeDocumentId(tree)) }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Files", style = MaterialTheme.typography.headlineMedium)
        Text(if (tree == null) "Choose a folder to browse" else "Choose another folder",
            Modifier.glass(50).clickable { pick.launch(null) }.padding(horizontal = 18.dp, vertical = 10.dp))
        if (result?.isFailure == true) Text("This folder can’t be read. Choose it again.")
        else if (tree != null && result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (result?.getOrNull()?.isEmpty() == true) Text("No visible files here.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(result?.getOrNull().orEmpty(), key = { it.id }) { e ->
                Row(Modifier.fillMaxWidth().glass(20).clickable {
                    if (e.dir) stack = stack + e.id else onOpen(D.buildDocumentUriUsingTree(tree!!, e.id))
                }.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(if (e.dir) "📁" else "📄")
                    Text(e.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!e.dir) Text("${e.size / 1024} KB", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
