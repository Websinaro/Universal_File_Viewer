package com.universalfileviewer.core.common

/** Result of [sanitizeDisplayName]. [modified] is true if anything was removed or shortened. */
data class SanitizedName(val value: String, val modified: Boolean)

const val MAX_DISPLAY_NAME_LENGTH = 255
const val UNNAMED_FILE = "unnamed"

/**
 * File names come from document providers and are untrusted. This removes what could be used to
 * spoof or break the UI: path components, control characters, and Unicode bidirectional
 * override/isolate characters (which can make "photo\u202Egnp.exe" display as "photoexe.png").
 * The result is capped at [MAX_DISPLAY_NAME_LENGTH] code points and is never empty.
 */
fun sanitizeDisplayName(raw: String?): SanitizedName {
    if (raw == null) return SanitizedName(UNNAMED_FILE, modified = true)

    // Keep only the last path component, if the provider handed us something path-like.
    val afterSlash = raw.substringAfterLast('/')
    var modified = afterSlash.length != raw.length

    val out = StringBuilder(minOf(afterSlash.length, MAX_DISPLAY_NAME_LENGTH))
    var codePoints = 0
    var i = 0
    while (i < afterSlash.length) {
        val cp = afterSlash.codePointAt(i)
        i += Character.charCount(cp)
        if (Character.isISOControl(cp) || isBidiControl(cp)) {
            modified = true
            continue
        }
        if (codePoints >= MAX_DISPLAY_NAME_LENGTH) {
            modified = true
            break
        }
        out.appendCodePoint(cp)
        codePoints++
    }

    val trimmed = out.toString().trim()
    if (trimmed.length != out.length) modified = true
    if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") {
        return SanitizedName(UNNAMED_FILE, modified = true)
    }
    return SanitizedName(trimmed, modified)
}

private fun isBidiControl(cp: Int): Boolean =
    cp == 0x200E || cp == 0x200F || // LRM, RLM
        cp in 0x202A..0x202E ||     // LRE, RLE, PDF, LRO, RLO
        cp in 0x2066..0x2069        // LRI, RLI, FSI, PDI
