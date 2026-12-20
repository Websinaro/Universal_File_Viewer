package com.universalfileviewer.core.metadata

import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE

enum class EntryKind { FILE, DIRECTORY }

/**
 * Unprocessed facts about a file as reported by a provider (SAF, MediaStore, java.io.File...).
 * Everything in here is untrusted and possibly missing.
 */
data class RawFileInfo(
    val uri: String,
    val displayName: String?,
    val sizeBytes: Long = UNKNOWN_SIZE,
    val mimeType: String? = null,
    val lastModifiedMillis: Long? = null,
    val isDirectory: Boolean = false,
    val warnings: List<String> = emptyList(),
)

/**
 * Normalised, safe-to-display metadata. This is *not* the detected format: [extension] and
 * [declaredMimeType] are only hints and must never decide how a file is previewed.
 */
data class FileMetadata(
    val uri: String,
    /** Sanitised file name, never empty. */
    val displayName: String,
    /** File name without its last extension (`archive.tar.gz` -> `archive.tar`). */
    val baseName: String,
    /** Last extension, lower-case, no dot; empty if none (`archive.tar.gz` -> `gz`). */
    val extension: String,
    /** All extensions, lower-case (`archive.tar.gz` -> `[tar, gz]`). Empty if none. */
    val extensions: List<String>,
    /** Unix-style hidden file (name starts with a dot). */
    val isHidden: Boolean,
    val kind: EntryKind,
    /** Size in bytes; 0 for directories; [UNKNOWN_SIZE] if the provider did not say. */
    val sizeBytes: Long,
    /** MIME type claimed by the provider (lower-case, parameters removed) or null. Untrusted. */
    val declaredMimeType: String?,
    val lastModifiedMillis: Long?,
    val warnings: List<String> = emptyList(),
) {
    val isSizeKnown: Boolean get() = sizeBytes != UNKNOWN_SIZE
    val isDirectory: Boolean get() = kind == EntryKind.DIRECTORY
}
