package com.universalfileviewer.core.fileaccess

import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.nio.channels.FileChannel

/**
 * Random-access [ByteSource] backed by a [FileChannel] that was obtained from a
 * read-only stream (`FileInputStream`). Reads are positional (`pread`), so they neither
 * move a shared cursor nor need locking.
 *
 * @param owner closed together with the channel (usually the stream/descriptor that owns it).
 */
class FileChannelByteSource(
    private val channel: FileChannel,
    override val size: Long,
    private val owner: Closeable,
) : ByteSource {

    @Volatile
    private var closed = false

    override val isRandomAccess: Boolean get() = true

    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        checkReadArguments(position, buffer, offset, length)
        if (closed) throw SourceClosedException()
        if (length == 0) return 0
        try {
            return channel.read(ByteBuffer.wrap(buffer, offset, length), position)
        } catch (e: ClosedChannelException) {
            // Includes ClosedByInterruptException: the JDK closes the channel when a thread blocked
            // in a read is interrupted (that is how coroutine cancellation/timeouts stop a read).
            closed = true
            throw SourceClosedException(e)
        }
    }

    override fun close() {
        closed = true
        try {
            channel.close()
        } finally {
            owner.close()
        }
    }
}

/** Factory functions for the JVM-level sources. All of them open files read-only. */
object ByteSources {
    /** Opens [file] for reading. The file is never opened with a write mode. */
    fun forFile(file: File): ByteSource {
        if (file.isDirectory) throw NotAFileException(file.name)
        val stream = FileInputStream(file) // throws FileNotFoundException if missing/unreadable
        try {
            val channel = stream.channel
            return FileChannelByteSource(channel, channel.size(), stream)
        } catch (e: IOException) {
            stream.close()
            throw e
        }
    }

    fun forBytes(bytes: ByteArray): ByteSource = InMemoryByteSource(bytes)
}
