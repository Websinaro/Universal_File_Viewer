package com.universalfileviewer.core.fileaccess

/**
 * Resource limits applied by [SafeByteReader]. File content is untrusted input, so every
 * read is bounded in both memory and time.
 */
data class ReadLimits(
    /** Largest buffer that a single read call may allocate. Default: 16 MiB. */
    val maxSingleReadBytes: Int = DEFAULT_MAX_SINGLE_READ_BYTES,
    /** Timeout used by the suspend read functions when the caller passes none. Default: 30 s. */
    val defaultTimeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) {
    init {
        require(maxSingleReadBytes > 0) { "maxSingleReadBytes must be positive" }
        require(defaultTimeoutMillis > 0) { "defaultTimeoutMillis must be positive" }
    }

    companion object {
        const val DEFAULT_MAX_SINGLE_READ_BYTES: Int = 16 * 1024 * 1024
        const val DEFAULT_TIMEOUT_MILLIS: Long = 30_000L
    }
}
