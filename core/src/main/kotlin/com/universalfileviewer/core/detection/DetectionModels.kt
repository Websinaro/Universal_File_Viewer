package com.universalfileviewer.core.detection

import com.universalfileviewer.core.encoding.TextEncodingInfo
import com.universalfileviewer.core.signatures.FileFormat

enum class ContentCategory {
    EMPTY, TEXT, STRUCTURED_DATA, IMAGE, DOCUMENT, AUDIO, VIDEO, ARCHIVE, EXECUTABLE, MODEL_3D, DATABASE, BINARY
}

/** How trustworthy the identification is. Independent of whether a viewer exists. */
enum class DetectionStatus {
    /** Content evidence (and any validation) agree. */
    KNOWN,
    /** Plausible, but the evidence is weak or partly circumstantial. */
    PROBABLE,
    /** Nothing recognised. Only generic inspection is possible. */
    UNKNOWN,
    /** Looks like a known format but fails validation (truncated, damaged, wrong structure). */
    CORRUPTED,
    /** Recognised, but this app has no parser or viewer planned for it; identification only. */
    UNSUPPORTED,
    /** Recognised, and the content is encrypted. */
    ENCRYPTED,
    /** Several formats fit equally well. */
    AMBIGUOUS,
}

enum class DetectionMethod {
    MAGIC_SIGNATURE, BINARY_STRUCTURE, TEXT_ANALYSIS, MIME_TYPE, EXTENSION, FALLBACK
}

/** Kinds of viewer. [degradesTo] says which simpler viewer takes over if this one is not installed. */
enum class PreviewType {
    TEXT, JSON_TREE, XML_TREE, YAML, TABLE, IMAGE, SVG, PDF, OFFICE_DOCUMENT, SPREADSHEET, PRESENTATION,
    AUDIO, VIDEO, ARCHIVE, MODEL_3D, EXECUTABLE_INSPECTOR, HEX, FALLBACK_TEXT, FALLBACK_HEX;

    val degradesTo: PreviewType?
        get() = when (this) {
            JSON_TREE, XML_TREE, YAML, TABLE, SVG -> TEXT
            TEXT -> FALLBACK_TEXT
            FALLBACK_TEXT -> FALLBACK_HEX
            FALLBACK_HEX -> null
            else -> FALLBACK_HEX
        }
}

/** The common result model of the detection engine. */
data class DetectedFileInfo(
    val filename: String,
    val extension: String,
    /** Size in bytes or UNKNOWN_SIZE. */
    val fileSize: Long,
    /** MIME type claimed by the provider (untrusted, supporting evidence only). */
    val mimeType: String?,
    val detectedFormat: FileFormat,
    /** 0.0 .. 1.0 */
    val confidence: Double,
    val contentCategory: ContentCategory,
    val status: DetectionStatus,
    val encoding: TextEncodingInfo?,
    /** The viewer that will be used, after taking the installed viewers into account. */
    val previewType: PreviewType,
    /** The viewer this format would ideally get. Differs from [previewType] while no engine exists. */
    val intendedPreview: PreviewType,
    val detectionMethod: DetectionMethod,
    val metadata: Map<String, String> = emptyMap(),
    val warnings: List<String> = emptyList(),
)
