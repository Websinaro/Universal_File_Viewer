package com.universalfileviewer.core.fileaccess

/** A [ByteSource] over an array. Intended for small fixtures and tests; the array is not copied. */
class InMemoryByteSource(private val bytes: ByteArray) : ByteSource {
    @Volatile
    private var closed = false

    override val size: Long get() = bytes.size.toLong()
    override val isRandomAccess: Boolean get() = true

    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        checkReadArguments(position, buffer, offset, length)
        if (closed) throw SourceClosedException()
        if (length == 0) return 0
        if (position >= bytes.size) return -1
        val n = minOf(length.toLong(), bytes.size - position).toInt()
        System.arraycopy(bytes, position.toInt(), buffer, offset, n)
        return n
    }

    override fun close() {
        closed = true
    }
}
