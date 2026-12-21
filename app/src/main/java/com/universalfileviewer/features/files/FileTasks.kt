package com.universalfileviewer.features.files

import android.os.Environment
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** Outlives the Files screen, so switching tabs keeps your place and running operations. */
internal object FileTasks {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val path = mutableStateOf(Environment.getExternalStorageDirectory().path)
    val sort = mutableStateOf("Name")
    val asList = mutableStateOf(false)
    val clip = mutableStateOf<Pair<File, Boolean>?>(null)
    val message = mutableStateOf<String?>(null)
    val busy = mutableStateOf(false)
    val version = mutableIntStateOf(0)
    val scrolls = HashMap<String, LazyGridState>()

    fun perform(action: () -> Unit) {
        if (busy.value) {
            message.value = "Please wait for the current operation to finish"
            return
        }
        busy.value = true
        message.value = null
        scope.launch {
            message.value = runCatching(action).exceptionOrNull()?.message
            busy.value = false
            version.intValue++
        }
    }
}
