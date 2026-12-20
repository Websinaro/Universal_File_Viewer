package com.universalfileviewer.core.mime

import com.universalfileviewer.core.detection.ContentCategory
import com.universalfileviewer.core.signatures.FileFormat
import com.universalfileviewer.core.signatures.FormatRegistry
import java.util.Locale

/**
 * Maps provider-declared MIME types to formats. A declared MIME type is only supporting
 * evidence: it is never allowed to override what the content says.
 */
object MimeDetector {

    private val GENERIC = setOf("application/octet-stream", "binary/octet-stream", "application/unknown", "*/*")

    private val aliases: Map<String, String> = mapOf(
        "image/jpg" to "jpeg", "image/pjpeg" to "jpeg", "image/x-png" to "png", "image/x-ms-bmp" to "bmp",
        "image/vnd.microsoft.icon" to "ico", "image/x-icon" to "ico",
        "application/x-zip-compressed" to "zip", "application/x-zip" to "zip",
        "application/x-gzip" to "gz", "application/x-rar-compressed" to "rar", "application/x-rar" to "rar",
        "audio/x-wav" to "wav", "audio/wave" to "wav", "audio/x-flac" to "flac", "audio/mp3" to "mp3",
        "audio/x-aiff" to "aiff", "audio/x-m4a" to "m4a", "audio/x-midi" to "midi",
        "video/x-m4v" to "mp4",
        "application/x-msdownload" to "pe", "application/x-dosexec" to "pe", "application/x-executable" to "elf",
        "application/x-sharedlib" to "elf", "application/x-sqlite3" to "sqlite",
        "text/xml" to "xml", "application/javascript" to "js", "application/x-javascript" to "js",
        "application/x-yaml" to "yaml", "text/yaml" to "yaml", "text/x-yaml" to "yaml",
        "application/x-sh" to "sh", "text/x-shellscript" to "sh", "application/x-msdos-program" to "pe",
        "text/x-c" to "c", "text/x-c++" to "cpp", "text/x-script.python" to "py", "application/x-python-code" to "py",
        "application/vnd.ms-word" to "doc", "model/gltf+json" to "gltf",
    )

    private val canonical: Map<String, String> by lazy {
        val map = HashMap<String, String>()
        // First format listed for a MIME type wins, so "text/plain" resolves to plain text.
        for (f in FormatRegistry.all) {
            val m = f.mimeType ?: continue
            if (m == "application/octet-stream") continue
            map.getOrPut(m) { f.id }
        }
        map
    }

    fun normalise(declared: String?): String? {
        val m = declared?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return null
        return if (m.contains('/')) m else null
    }

    /** True for null, blank and "application/octet-stream"-like types that carry no information. */
    fun isGeneric(declared: String?): Boolean {
        val m = normalise(declared) ?: return true
        return m in GENERIC
    }

    fun formatFor(declared: String?): FileFormat? {
        val m = normalise(declared) ?: return null
        if (m in GENERIC) return null
        val id = aliases[m] ?: canonical[m] ?: return null
        return FormatRegistry.byId(id)?.takeUnless { it.id.startsWith("unknown") }
    }

    /**
     * Does the declared type fit the detected [format]? Unknown or generic declarations always
     * "fit" (there is nothing to contradict). Any `text/*` type fits text-like formats.
     */
    fun isCompatible(declared: String?, format: FileFormat): Boolean {
        val m = normalise(declared)
        if (m == null || m in GENERIC) return true
        if (m == format.mimeType?.lowercase(Locale.ROOT)) return true
        val mapped = formatFor(m)
        if (mapped != null) {
            return mapped.id == format.id || (mapped.isGenericText && format.isTextBased)
        }
        val textLike = format.isTextBased || format.category == ContentCategory.TEXT || format.category == ContentCategory.STRUCTURED_DATA
        if (m.startsWith("text/") && textLike) return true
        // A type we do not know about cannot be checked; do not raise a false alarm.
        return m !in canonical && m !in aliases
    }
}
