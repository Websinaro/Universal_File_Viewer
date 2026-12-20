package com.universalfileviewer.domain.models

import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.metadata.FileMetadata
import java.io.Closeable

/** An opened, readable file. Closing it releases the underlying descriptor. */
class OpenedFile(
    val metadata: FileMetadata,
    val reader: SafeByteReader,
) : Closeable {
    override fun close() = reader.close()
}

/** Platform-neutral reference to a file (a `content://` URI string on Android). */
@JvmInline
value class FileLocation(val value: String) {
    init {
        require(value.isNotBlank()) { "File location cannot be blank" }
    }
}
