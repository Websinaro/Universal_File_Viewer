package com.universalfileviewer.core.fileaccess

import java.io.IOException

/** The caller asked for more bytes in one call than [ReadLimits.maxSingleReadBytes] allows. */
class ReadLimitExceededException(
    val requested: Long,
    val limit: Long,
) : IllegalArgumentException("Requested $requested bytes, but a single read is limited to $limit bytes")

/** The requested offset lies beyond the end of a file whose size is known. */
class ReadOutOfBoundsException(
    val offset: Long,
    val size: Long,
) : IllegalArgumentException("Offset $offset exceeds file size $size")

/** The reader or the underlying source was closed (explicitly, or by cancellation/interruption). */
class SourceClosedException(cause: Throwable? = null) : IOException("The file source is closed", cause)

/** An operation needs the file size (for example "last N bytes") but the provider did not report one. */
class UnknownSizeException : IllegalStateException("The size of this file is unknown")

/** The selected entry is a directory (or otherwise not a regular readable file). */
class NotAFileException(name: String) : IOException("'$name' is not a regular file")

/** The provider refused read access (missing, revoked or never-granted URI permission). */
class FileAccessDeniedException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The file cannot be opened: it vanished, the provider is gone, or it is a virtual document. */
class FileNotAvailableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Random access was requested on a stream that can only be read forward and the skip would be too expensive. */
class NotSeekableException(message: String) : IOException(message)
