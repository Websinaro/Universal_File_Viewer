package com.universalfileviewer.domain.usecases

import com.universalfileviewer.core.fileaccess.NotAFileException
import com.universalfileviewer.core.fileaccess.ReadLimits
import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import com.universalfileviewer.domain.models.FileLocation
import com.universalfileviewer.domain.models.OpenedFile
import com.universalfileviewer.domain.repositories.FileRepository

/**
 * Describes and opens a file for inspection.
 *
 * The size reported by the source (what we can actually read) wins over the size the provider
 * claimed; a mismatch is surfaced as a warning rather than trusted silently.
 */
class OpenFileUseCase(
    private val repository: FileRepository,
    private val limits: ReadLimits = ReadLimits(),
) {
    suspend operator fun invoke(location: FileLocation): OpenedFile {
        val described = repository.describe(location)
        if (described.isDirectory) throw NotAFileException(described.displayName)

        val source = repository.open(location, described.sizeBytes)
        try {
            var metadata = described
            val actual = source.size
            if (actual != UNKNOWN_SIZE) {
                val warnings = if (described.isSizeKnown && described.sizeBytes != actual) {
                    described.warnings + "The provider reported ${described.sizeBytes} bytes but the file contains $actual bytes"
                } else {
                    described.warnings
                }
                metadata = described.copy(sizeBytes = actual, warnings = warnings)
            }
            return OpenedFile(metadata, SafeByteReader(source, limits))
        } catch (t: Throwable) {
            source.close()
            throw t
        }
    }
}
