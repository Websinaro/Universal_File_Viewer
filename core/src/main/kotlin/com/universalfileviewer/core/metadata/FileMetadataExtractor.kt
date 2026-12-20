package com.universalfileviewer.core.metadata

import com.universalfileviewer.core.common.sanitizeDisplayName
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale

/** Turns provider-reported [RawFileInfo] into trustworthy [FileMetadata]. Pure; no I/O except [extract] for `File`. */
object FileMetadataExtractor {

    fun extract(raw: RawFileInfo): FileMetadata {
        val warnings = raw.warnings.toMutableList()

        val name = sanitizeDisplayName(raw.displayName)
        if (raw.displayName == null) {
            warnings += "The provider did not supply a file name"
        } else if (name.modified) {
            warnings += "The file name contained path, control or direction-override characters, or was too long, and was sanitised for display"
        }

        val kind = if (raw.isDirectory) EntryKind.DIRECTORY else EntryKind.FILE
        val parts = if (kind == EntryKind.FILE) splitName(name.value) else NameParts(name.value, emptyList())

        val size = when {
            kind == EntryKind.DIRECTORY -> 0L
            raw.sizeBytes < 0 -> UNKNOWN_SIZE
            else -> raw.sizeBytes
        }

        return FileMetadata(
            uri = raw.uri,
            displayName = name.value,
            baseName = parts.baseName,
            extension = parts.extensions.lastOrNull().orEmpty(),
            extensions = parts.extensions,
            isHidden = name.value.length > 1 && name.value.startsWith('.'),
            kind = kind,
            sizeBytes = size,
            declaredMimeType = normaliseMime(raw.mimeType),
            lastModifiedMillis = raw.lastModifiedMillis?.takeIf { it > 0 },
            warnings = warnings,
        )
    }

    /** Convenience for plain JVM files (tests, desktop tooling). Does not open or read the file. */
    fun extract(file: File): FileMetadata {
        if (!file.exists()) throw FileNotFoundException(file.path)
        return extract(
            RawFileInfo(
                uri = file.toURI().toString(),
                displayName = file.name,
                sizeBytes = if (file.isFile) file.length() else 0L,
                lastModifiedMillis = file.lastModified(),
                isDirectory = file.isDirectory,
            )
        )
    }

    private class NameParts(val baseName: String, val extensions: List<String>)

    private fun splitName(name: String): NameParts {
        // A leading dot marks a hidden file, it does not start an extension (".bashrc" has none).
        // A trailing dot means "no extension" ("file." -> none).
        if (name.endsWith('.')) return NameParts(name, emptyList())
        val stem = if (name.startsWith('.')) name.substring(1) else name
        val pieces = stem.split('.')
        if (pieces.size < 2) return NameParts(name, emptyList())

        val extensions = pieces.drop(1).filter { it.isNotEmpty() }.map { it.lowercase(Locale.ROOT) }
        if (extensions.isEmpty()) return NameParts(name, emptyList())

        // Base name is the original name minus ".<last extension>", preserving original case.
        val lastDot = name.lastIndexOf('.')
        return NameParts(name.substring(0, lastDot), extensions)
    }

    private fun normaliseMime(raw: String?): String? {
        val m = raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return null
        return if (m.isNotEmpty() && m.contains('/')) m else null
    }
}
