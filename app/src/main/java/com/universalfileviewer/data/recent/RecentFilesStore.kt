package com.universalfileviewer.data.recent

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A remembered file. Only the URI and a few labels are stored, never file content. [uri] is a
 * `content://` URI; it is only reopenable if the provider granted a persistable read permission.
 */
data class RecentFile(
    val uri: String,
    val name: String,
    val sizeBytes: Long,
    val formatName: String,
    val openedAtMillis: Long,
)

class RecentFilesStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("recent_files", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val files: StateFlow<List<RecentFile>> = state.asStateFlow()

    /** Adds or moves [file] to the top and trims the list to [max]. Returns the URIs that fell off the end. */
    fun add(file: RecentFile, max: Int): List<String> {
        val merged = listOf(file) + state.value.filter { it.uri != file.uri }
        val kept = merged.take(max)
        val dropped = merged.drop(max).map { it.uri }
        publish(kept)
        return dropped
    }

    fun remove(uri: String) = publish(state.value.filter { it.uri != uri })

    /** Returns the URIs that were removed so the caller can release their permissions. */
    fun clear(): List<String> {
        val old = state.value.map { it.uri }
        publish(emptyList())
        return old
    }

    private fun publish(list: List<RecentFile>) {
        state.value = list
        val arr = JSONArray()
        for (f in list) {
            arr.put(
                JSONObject()
                    .put("uri", f.uri).put("name", f.name).put("size", f.sizeBytes)
                    .put("format", f.formatName).put("at", f.openedAtMillis)
            )
        }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    private fun load(): List<RecentFile> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val uri = o.optString("uri")
                if (uri.isBlank()) null
                else RecentFile(uri, o.optString("name", "unnamed"), o.optLong("size", -1), o.optString("format", ""), o.optLong("at", 0))
            }
        } catch (e: JSONException) {
            emptyList() // A corrupted list is dropped rather than crashing the app.
        }
    }

    private companion object { const val KEY = "list" }
}
