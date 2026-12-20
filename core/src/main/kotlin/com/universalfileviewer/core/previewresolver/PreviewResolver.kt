package com.universalfileviewer.core.previewresolver

import com.universalfileviewer.core.detection.ContentCategory
import com.universalfileviewer.core.detection.DetectionStatus
import com.universalfileviewer.core.detection.PreviewType
import com.universalfileviewer.core.signatures.FileFormat

class PreviewCandidate(
    val format: FileFormat,
    val status: DetectionStatus,
    val confidence: Double,
)

/** A rule proposes a viewer for a candidate, or returns null to let the next rule decide. */
fun interface PreviewRule {
    fun choose(candidate: PreviewCandidate): PreviewType?
}

class PreviewDecision(
    /** The viewer to open (always one that is installed). */
    val type: PreviewType,
    /** The viewer the format would get if every engine existed. */
    val intended: PreviewType,
)

/**
 * Strategy-based router from detection result to viewer. It decides from the detected format,
 * status and confidence, never from the file extension. [available] lists the viewers that are
 * actually installed; anything else degrades along [PreviewType.degradesTo] until it reaches
 * one that exists, so no file ever ends up without a viewer.
 */
class PreviewResolver(
    val available: Set<PreviewType>,
    private val rules: List<PreviewRule> = DEFAULT_RULES,
) {
    init {
        require(PreviewType.FALLBACK_HEX in available && PreviewType.FALLBACK_TEXT in available) {
            "The text and hex fallback viewers must always be available"
        }
    }

    fun resolve(candidate: PreviewCandidate): PreviewDecision {
        val intended = rules.firstNotNullOf { it.choose(candidate) }
        var chosen = intended
        while (chosen !in available) chosen = chosen.degradesTo ?: PreviewType.FALLBACK_HEX
        return PreviewDecision(chosen, intended)
    }

    companion object {
        /** What exists before any dedicated engine has been built. */
        val FALLBACKS_ONLY: Set<PreviewType> = setOf(PreviewType.FALLBACK_TEXT, PreviewType.FALLBACK_HEX)

        /**
         * The viewers whose *engines* exist as of Phase 4 (text, hex, JSON/XML/CSV/YAML structure).
         * Use this once the matching UI screens exist; the default stays fallback-only until then.
         */
        val TEXT_AND_BINARY_ENGINES: Set<PreviewType> = FALLBACKS_ONLY + setOf(
            PreviewType.TEXT, PreviewType.HEX, PreviewType.JSON_TREE, PreviewType.XML_TREE, PreviewType.YAML, PreviewType.TABLE,
        )

        private fun textual(f: FileFormat) = f.isTextBased || f.category == ContentCategory.TEXT
        private fun fallbackFor(f: FileFormat) = if (textual(f)) PreviewType.FALLBACK_TEXT else PreviewType.FALLBACK_HEX
        private val FALLBACK_LIKE = setOf(PreviewType.HEX, PreviewType.FALLBACK_TEXT, PreviewType.FALLBACK_HEX)

        val DEFAULT_RULES: List<PreviewRule> = listOf(
            PreviewRule { c -> if (c.format.category == ContentCategory.EMPTY) PreviewType.FALLBACK_TEXT else null },
            // Damaged or encrypted content cannot be trusted to a dedicated parser (archive listings
            // are still readable when entries are encrypted).
            PreviewRule { c ->
                when {
                    c.status == DetectionStatus.CORRUPTED -> fallbackFor(c.format)
                    c.status == DetectionStatus.ENCRYPTED && c.format.preview != PreviewType.ARCHIVE -> fallbackFor(c.format)
                    else -> null
                }
            },
            PreviewRule { c -> if (c.status == DetectionStatus.UNSUPPORTED) fallbackFor(c.format) else null },
            // Unknown, ambiguous or very low confidence: generic inspection (a plain hex view for raw binary).
            PreviewRule { c ->
                if (c.status == DetectionStatus.UNKNOWN || c.status == DetectionStatus.AMBIGUOUS || c.confidence < 0.5) {
                    if (c.format.preview in FALLBACK_LIKE) c.format.preview else fallbackFor(c.format)
                } else null
            },
            PreviewRule { c -> c.format.preview },
        )
    }
}
