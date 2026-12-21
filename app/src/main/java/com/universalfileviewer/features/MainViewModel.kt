package com.universalfileviewer.features

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.universalfileviewer.UfvApplication
import com.universalfileviewer.core.fileaccess.FileAccessDeniedException
import com.universalfileviewer.core.fileaccess.FileNotAvailableException
import com.universalfileviewer.core.fileaccess.NotAFileException
import com.universalfileviewer.data.fileaccess.UriPermissions
import com.universalfileviewer.data.recent.RecentFile
import com.universalfileviewer.domain.models.FileLocation
import com.universalfileviewer.features.preview.PreviewSession
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch

enum class Tab { HOME, BROWSE, RECENT, SETTINGS, TOOLS }

sealed interface OpenState {
    data object Idle : OpenState
    data class Loading(val label: String) : OpenState
    data class Failed(val uri: String, val message: String) : OpenState
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as UfvApplication).container

    val settings = container.settings.settings
    val recents = container.recents.files

    var tab by mutableStateOf(Tab.HOME)
    /** Non-null while the preview workspace is showing. */
    var session by mutableStateOf<PreviewSession?>(null)
        private set
    var openState by mutableStateOf<OpenState>(OpenState.Idle)
        private set

    private var openJob: Job? = null

    /**
     * Opens [uri] read-only, analyses it and shows the preview workspace.
     * [fromPicker]: the URI came from ACTION_OPEN_DOCUMENT, so a persistable read grant is requested
     * to keep it in the recent list across restarts.
     */
    var forceHex = false

    fun open(uri: Uri, fromPicker: Boolean) {
        openJob?.cancel()
        openJob = viewModelScope.launch {
            openState = OpenState.Loading(uri.lastPathSegment ?: "file")
            val resolver = getApplication<Application>().contentResolver
            if (fromPicker) UriPermissions.persistRead(resolver, uri) // best effort; NotPersistable is fine

            var opened: com.universalfileviewer.domain.models.OpenedFile? = null
            try {
                opened = container.openFile(FileLocation(uri.toString()))
                val info = container.analyzer.analyze(opened)
                val old = session
                session = PreviewSession(opened, info).also { it.sourceUri = uri; if (forceHex) it.selectedTab = com.universalfileviewer.features.preview.WorkspaceTab.HEX }
                forceHex = false
                opened = null // ownership moved to the session
                old?.close()
                openState = OpenState.Idle

                val dropped = container.recents.add(
                    RecentFile(
                        uri = uri.toString(),
                        name = info.filename,
                        sizeBytes = info.fileSize,
                        formatName = info.detectedFormat.displayName,
                        openedAtMillis = System.currentTimeMillis(),
                    ),
                    settings.value.maxRecentFiles,
                )
                dropped.forEach { UriPermissions.releaseRead(resolver, Uri.parse(it)) }
            } catch (e: TimeoutCancellationException) {
                openState = OpenState.Failed(uri.toString(), "Reading this file timed out. The storage provider may be slow or offline.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                openState = OpenState.Failed(uri.toString(), describeFailure(e))
            } finally {
                opened?.close()
            }
        }
    }

    fun dismissError() { openState = OpenState.Idle }

    fun closePreview() {
        val old = session ?: return
        session = null
        // Close after the exit animation so viewers still on screen never read a closed file.
        viewModelScope.launch {
            kotlinx.coroutines.delay(600)
            old.close()
        }
    }

    fun forgetRecent(uri: String) {
        container.recents.remove(uri)
        UriPermissions.releaseRead(getApplication<Application>().contentResolver, Uri.parse(uri))
    }

    fun clearRecents() {
        val resolver = getApplication<Application>().contentResolver
        container.recents.clear().forEach { UriPermissions.releaseRead(resolver, Uri.parse(it)) }
    }

    fun updateSettings(transform: (com.universalfileviewer.data.settings.AppSettings) -> com.universalfileviewer.data.settings.AppSettings) =
        container.settings.update(transform)

    override fun onCleared() {
        session?.close()
        super.onCleared()
    }

    private fun describeFailure(e: Exception): String = when (e) {
        is FileAccessDeniedException -> "Access to this file is no longer allowed. Pick it again with the file picker."
        is FileNotAvailableException -> "This file is no longer available (moved, deleted, or its storage provider is gone)."
        is NotAFileException -> "That is a folder, not a file."
        is IOException -> "The file could not be read: ${e.message ?: e.javaClass.simpleName}"
        else -> "Unexpected error: ${e.message ?: e.javaClass.simpleName}"
    }
}
