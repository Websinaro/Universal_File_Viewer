package com.universalfileviewer.core.fileaccess

import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout

/**
 * Bounded, read-only access to the bytes of a file.
 *
 * Guarantees:
 *  - never allocates more than [ReadLimits.maxSingleReadBytes] per call (so multi-gigabyte
 *    files are only ever touched through small windows);
 *  - never allocates more than the bytes that actually exist after the requested offset;
 *  - offers no way to write, truncate or delete;
 *  - the suspend variants run off the caller's thread, honour cancellation and a timeout.
 *
 * Behaviour at the edges (kept compatible with the original prototype):
 *  - negative offset or count  -> [IllegalArgumentException]
 *  - offset  > size            -> [ReadOutOfBoundsException] (an [IllegalArgumentException])
 *  - offset == size            -> empty array
 *  - count past the end        -> the bytes up to end of file
 *
 * Cancelling or timing out a suspend read interrupts the blocked thread. For file-channel
 * backed sources the JDK then closes the channel, so **the reader must be considered closed
 * after a cancelled or timed-out read**; later reads throw [SourceClosedException].
 */
class SafeByteReader(
    private val source: ByteSource,
    val limits: ReadLimits = ReadLimits(),
) : Closeable {

    @Volatile
    private var closed = false

    /** File size in bytes or [UNKNOWN_SIZE]. */
    val size: Long get() = source.size
    val isSizeKnown: Boolean get() = source.size != UNKNOWN_SIZE
    val isRandomAccess: Boolean get() = source.isRandomAccess

    fun readFirstBytes(count: Int): ByteArray = readRange(0L, count)

    fun readRange(offset: Long, count: Int): ByteArray {
        require(offset >= 0) { "Offset cannot be negative: $offset" }
        require(count >= 0) { "Count cannot be negative: $count" }
        if (closed) throw SourceClosedException()

        val fileSize = source.size
        val effectiveCount: Int
        if (fileSize != UNKNOWN_SIZE) {
            if (offset > fileSize) throw ReadOutOfBoundsException(offset, fileSize)
            effectiveCount = minOf(count.toLong(), fileSize - offset).toInt()
        } else {
            effectiveCount = count
        }
        if (effectiveCount > limits.maxSingleReadBytes) {
            throw ReadLimitExceededException(effectiveCount.toLong(), limits.maxSingleReadBytes.toLong())
        }
        if (effectiveCount == 0) return ByteArray(0)
        if (offset > Long.MAX_VALUE - effectiveCount) throw ReadOutOfBoundsException(offset, fileSize)

        val buffer = ByteArray(effectiveCount)
        var filled = 0
        while (filled < effectiveCount) {
            val n = source.read(offset + filled, buffer, filled, effectiveCount - filled)
            if (n < 0) break
            if (n == 0) throw IOException("The file source returned 0 bytes for a non-empty read at ${offset + filled}")
            filled += n
        }
        return if (filled == effectiveCount) buffer else buffer.copyOf(filled)
    }

    /** Reads the last [count] bytes (fewer if the file is shorter). Requires a known size. */
    fun readLastBytes(count: Int): ByteArray {
        require(count >= 0) { "Count cannot be negative: $count" }
        val fileSize = source.size
        if (fileSize == UNKNOWN_SIZE) throw UnknownSizeException()
        val start = maxOf(0L, fileSize - count)
        return readRange(start, count)
    }

    suspend fun readFirstBytesAsync(
        count: Int,
        timeoutMillis: Long = limits.defaultTimeoutMillis,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): ByteArray = readRangeAsync(0L, count, timeoutMillis, dispatcher)

    suspend fun readRangeAsync(
        offset: Long,
        count: Int,
        timeoutMillis: Long = limits.defaultTimeoutMillis,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): ByteArray = withTimeout(timeoutMillis) {
        runInterruptible(dispatcher) { readRange(offset, count) }
    }

    suspend fun readLastBytesAsync(
        count: Int,
        timeoutMillis: Long = limits.defaultTimeoutMillis,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): ByteArray = withTimeout(timeoutMillis) {
        runInterruptible(dispatcher) { readLastBytes(count) }
    }

    override fun close() {
        closed = true
        source.close()
    }

    companion object {
        /** Convenience for plain JVM files (tests, desktop tooling). Opens the file read-only. */
        fun forFile(file: File, limits: ReadLimits = ReadLimits()): SafeByteReader =
            SafeByteReader(ByteSources.forFile(file), limits)
    }
}
