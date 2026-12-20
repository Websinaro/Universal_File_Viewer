package com.universalfileviewer.domain.repositories

import com.universalfileviewer.core.fileaccess.ByteSource
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import com.universalfileviewer.core.metadata.FileMetadata
import com.universalfileviewer.domain.models.FileLocation

/**
 * Read-only gateway to files. The only implementation that touches the Android framework lives
 * in the app module; the rest of the system sees just this interface.
 */
interface FileRepository {
    /** Reads (untrusted) metadata. Never reads file content. */
    suspend fun describe(location: FileLocation): FileMetadata

    /**
     * Opens the file read-only. [declaredSize] is the provider-reported size, used only by sources
     * that cannot determine the size themselves.
     */
    suspend fun open(location: FileLocation, declaredSize: Long = UNKNOWN_SIZE): ByteSource
}
