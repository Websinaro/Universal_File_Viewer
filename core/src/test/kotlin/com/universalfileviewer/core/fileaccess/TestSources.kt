package com.universalfileviewer.core.fileaccess

/**
 * Deterministic synthetic file of arbitrary (multi-gigabyte) size that uses no memory:
 * the byte at position p is [byteAt]. Counts how many bytes were served.
 */
class SyntheticByteSource(
    override val size: Long,
    private val maxChunk: Int = Int.MAX_VALUE,
) : ByteSource {
    var bytesServed = 0L
        private set
    var closed = false
        private set

    override val isRandomAccess: Boolean get() = true

    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        checkReadArguments(position, buffer, offset, length)
        check(!closed) { "closed" }
        if (length == 0) return 0
        if (position >= size) return -1
        val n = minOf(length.toLong(), size - position, maxChunk.toLong()).toInt()
        for (i in 0 until n) buffer[offset + i] = byteAt(position + i)
        bytesServed += n
        return n
    }

    override fun close() {
        closed = true
    }

    companion object {
        fun byteAt(position: Long): Byte = ((position * 31 + 7) and 0xFF).toByte()
    }
}

/** A source that reports no size, like some streaming providers. */
class UnknownSizeSource(private val inner: ByteSource) : ByteSource by inner {
    override val size: Long get() = UNKNOWN_SIZE
}

/** A misbehaving source that never makes progress. */
class StalledSource : ByteSource {
    override val size: Long = 100
    override val isRandomAccess: Boolean = true
    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int = 0
    override fun close() = Unit
}

/** A source whose reads block until interrupted, to exercise timeouts. */
class BlockingSource : ByteSource {
    override val size: Long = 100
    override val isRandomAccess: Boolean = true
    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        Thread.sleep(60_000)
        return -1
    }
    override fun close() = Unit
}
