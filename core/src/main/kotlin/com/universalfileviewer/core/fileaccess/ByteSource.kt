package com.universalfileviewer.core.fileaccess

import java.io.Closeable

/** Value of [ByteSource.size] when the provider does not report a size. */
const val UNKNOWN_SIZE: Long = -1L

/**
 * A strictly read-only, position-addressed view of a file's bytes.
 *
 * The interface deliberately has no write, truncate or delete operation, so nothing built on
 * top of it can modify the original file. Implementations never load the whole file.
 */
interface ByteSource : Closeable {
    /** Size in bytes, or [UNKNOWN_SIZE]. */
    val size: Long

    /** `true` if any position can be read cheaply; `false` for forward-only streams. */
    val isRandomAccess: Boolean

    /**
     * Reads up to [length] bytes starting at absolute [position] into [buffer] at [offset].
     *
     * @return the number of bytes read (always >= 1 when [length] > 0 and data is available),
     *   `-1` if [position] is at or beyond end of file, or `0` only when [length] is 0.
     */
    fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int
}

internal fun checkReadArguments(position: Long, buffer: ByteArray, offset: Int, length: Int) {
    require(position >= 0) { "position cannot be negative: $position" }
    require(offset >= 0 && length >= 0 && offset <= buffer.size - length) {
        "offset=$offset length=$length is outside buffer of size ${buffer.size}"
    }
}
