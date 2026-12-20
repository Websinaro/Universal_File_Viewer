package com.universalfileviewer.features.preview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs

/**
 * Small page cache for lazily loaded rows (text lines, hex rows, CSV records). Pages are loaded
 * on demand by the visible list items, at most [maxPages] stay in memory, and the pages farthest
 * from the one just loaded are dropped first. [pages] is snapshot state, so composables that read
 * a page recompose when it arrives.
 */
class PagedCache<T : Any>(
    private val maxPages: Int = 24,
    private val loader: suspend (page: Long) -> T?,
) {
    private val pages = mutableStateMapOf<Long, T>()
    private val inFlight = HashSet<Long>()

    /** Last load failure, shown by the viewer instead of crashing. */
    var error by mutableStateOf<String?>(null)
        private set

    fun get(page: Long): T? = pages[page]

    suspend fun ensure(page: Long) {
        if (pages.containsKey(page)) return
        synchronized(inFlight) { if (!inFlight.add(page)) return }
        try {
            val value = loader(page)
            if (value != null) {
                pages[page] = value
                error = null
                if (pages.size > maxPages) {
                    val victim = pages.keys.maxByOrNull { abs(it - page) }
                    if (victim != null && victim != page) pages.remove(victim)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        } finally {
            synchronized(inFlight) { inFlight.remove(page) }
        }
    }

    fun clear() = pages.clear()
}
