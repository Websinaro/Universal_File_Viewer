package com.universalfileviewer.core.fileaccess

import java.io.IOException
import java.io.InputStream

/**
 * [ByteSource] for providers that only offer a forward-only stream (pipes, some network or
 * virtual document providers). Reading backwards re-opens the stream; reading far ahead
 * skips (and discards) bytes, so the distance is bounded by [maxSkipBytes].
 *
 * @param initial a stream already open at position 0 (closed by [close]); may be null.
 * @param reopen opens a fresh stream positioned at 0.
 */
class SequentialStreamByteSource(
    initial: InputStream?,
    override val size: Long = UNKNOWN_SIZE,
    private val maxSkipBytes: Long = DEFAULT_MAX_SKIP_BYTES,
    private val reopen: () -> InputStream,
) : ByteSource {

    private var stream: InputStream? = initial
    private var streamPosition = 0L
    private var closed = false
    private val scratch = ByteArray(SKIP_BUFFER_SIZE)

    override val isRandomAccess: Boolean get() = false

    @Synchronized
    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        checkReadArguments(position, buffer, offset, length)
        if (closed) throw SourceClosedException()
        if (length == 0) return 0

        val current = streamFor(position)

        val toSkip = position - streamPosition
        if (toSkip > maxSkipBytes) {
            throw NotSeekableException(
                "Reading at $position would require skipping $toSkip bytes of a forward-only stream (limit $maxSkipBytes)"
            )
        }
        if (toSkip > 0) {
            if (!skipFully(current, toSkip)) return -1
            streamPosition = position
        }

        val n = current.read(buffer, offset, length)
        if (n > 0) streamPosition += n
        return n
    }

    /** Returns a stream whose next byte is at or before [position], re-opening if we are past it. */
    private fun streamFor(position: Long): InputStream {
        val existing = stream
        if (existing != null && position >= streamPosition) return existing
        existing?.close()
        stream = null
        val fresh = reopen()
        stream = fresh
        streamPosition = 0L
        return fresh
    }

    private fun skipFully(input: InputStream, count: Long): Boolean {
        var remaining = count
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
                streamPosition += skipped
            } else {
                // skip() may legally return 0; fall back to reading and discarding.
                val r = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (r < 0) return false
                remaining -= r
                streamPosition += r
            }
        }
        return true
    }

    @Synchronized
    override fun close() {
        closed = true
        val s = stream
        stream = null
        s?.close()
    }

    companion object {
        const val DEFAULT_MAX_SKIP_BYTES: Long = 256L * 1024 * 1024
        private const val SKIP_BUFFER_SIZE = 8192
    }
}
