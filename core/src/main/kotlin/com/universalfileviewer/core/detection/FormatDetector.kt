package com.universalfileviewer.core.detection

import com.universalfileviewer.core.classification.ContentClassifier
import com.universalfileviewer.core.classification.ContentKind
import com.universalfileviewer.core.common.indexOfAscii
import com.universalfileviewer.core.common.u16le
import com.universalfileviewer.core.common.u32le
import com.universalfileviewer.core.encoding.TextEncodingInfo
import com.universalfileviewer.core.metadata.FileMetadata
import com.universalfileviewer.core.mime.MimeDetector
import com.universalfileviewer.core.signatures.FileFormat
import com.universalfileviewer.core.signatures.FormatRegistry
import com.universalfileviewer.core.signatures.MagicSignatureDetector
import com.universalfileviewer.core.signatures.SignatureMatch
import com.universalfileviewer.core.signatures.TarHeader
import com.universalfileviewer.core.signatures.Validation
import java.nio.charset.Charset

/**
 * Everything the detector may look at.
 *
 * @property head the first bytes of the file (a prefix; up to ~64 KiB)
 * @property tail the last few KiB (empty if the file is not larger than [head])
 * @property fileSize the real size, or [Long.MAX_VALUE] if unknown but at least `head.size`
 * @property sampleIsComplete [head] is the whole file
 */
class DetectionInput(
    val metadata: FileMetadata,
    val head: ByteArray,
    val tail: ByteArray,
    val fileSize: Long,
    val sampleIsComplete: Boolean,
    val zip: ZipPeek? = null,
)

class DetectionResult(
    val format: FileFormat,
    val status: DetectionStatus,
    val confidence: Double,
    val method: DetectionMethod,
    val encoding: TextEncodingInfo?,
    val metadata: Map<String, String>,
    val warnings: List<String>,
)

/**
 * Combines all evidence in the documented priority order:
 * signatures and header validation, binary structure, text analysis, declared MIME type,
 * extension, generic fallback. Extension and MIME never override what the content says.
 */
object FormatDetector {

    private class Structural(val formatId: String, val extensions: Set<String>, val confidence: Double, val check: (DetectionInput) -> Boolean)

    private val structural = listOf(
        // Binary STL has no magic number, but its size is exactly 84 + 50 * triangleCount.
        Structural("stl", setOf("stl"), 0.85) { i ->
            i.head.size >= 84 && i.fileSize != Long.MAX_VALUE && i.head.u32le(80).let { n -> n > 0 && 84L + 50L * n == i.fileSize }
        },
        // 3DS: the main chunk (0x4D4D) declares the total file length.
        Structural("3ds", setOf("3ds"), 0.85) { i ->
            i.head.size >= 6 && i.head.u16le(0) == 0x4D4D && i.head.u32le(2) == i.fileSize
        },
        // Old v7 tar has no "ustar" magic, but the header checksum is a strong structural check.
        Structural("tar", setOf("tar"), 0.8) { i -> TarHeader.checksumMatches(i.head) },
    )

    private val equivalentFormats = listOf(
        setOf("ogg", "opus"), setOf("mp4", "m4a", "3gp", "mov"), setOf("heic", "heif"), setOf("mkv", "webm"),
    )
    private val textRefinements = setOf("xml" to "svg", "xml" to "dae", "json" to "gltf")

    fun detect(input: DetectionInput): DetectionResult {
        val md = input.metadata
        val head = input.head
        val warnings = ArrayList<String>()
        val info = LinkedHashMap<String, String>()

        if (head.isEmpty()) {
            return DetectionResult(FormatRegistry.EMPTY_FILE, DetectionStatus.KNOWN, 1.0, DetectionMethod.BINARY_STRUCTURE, null, info, warnings)
        }

        val nameFormats = buildList {
            FormatRegistry.forFileName(md.displayName)?.let { add(it) }
            if (md.extension.isNotEmpty()) addAll(FormatRegistry.forExtension(md.extension))
        }
        val mimeFormat = MimeDetector.formatFor(md.declaredMimeType)
        val classification = ContentClassifier.classify(head, input.sampleIsComplete)

        // ---- 1/2. magic signatures + header validation ------------------------------------
        val confidentText = classification.kind == ContentKind.TEXT && (classification.encoding?.confidence ?: 0.0) >= 0.8
        val usable = MagicSignatureDetector.detect(head, input.fileSize).filter { m ->
            // Weak matches, and tiny invalid ones, inside something that clearly reads as text are
            // coincidences (e.g. a UTF-16 BOM looks like an MPEG frame sync), not evidence.
            val ignore = confidentText && (!m.isStrong || (!m.isValid && head.size < 32))
            !ignore
        }
        val valid = usable.filter { it.isValid }
        val result: DetectionResult? = when {
            valid.isNotEmpty() -> fromValidSignature(valid, input, nameFormats, mimeFormat, warnings, info)
            usable.isNotEmpty() -> fromInvalidSignature(usable, warnings, info)
            else -> null
        }
        if (result != null) return finish(result, md, nameFormats, warnings)

        // ---- 3. binary structure (extension-gated, validated by exact size relations) ------
        for (s in structural) {
            if (md.extension in s.extensions && s.check(input)) {
                val format = FormatRegistry.require(s.formatId)
                info["structure"] = "${format.displayName} layout verified"
                return finish(
                    DetectionResult(format, DetectionStatus.PROBABLE, s.confidence, DetectionMethod.BINARY_STRUCTURE, null, info, warnings),
                    md, nameFormats, warnings,
                )
            }
        }

        // ---- 5. text analysis (+ MIME, extension as supporting evidence) -------------------
        val encoding = classification.encoding
        if (classification.kind == ContentKind.TEXT && encoding != null) {
            info["encoding"] = encoding.name
            return finish(fromText(input, encoding, nameFormats, mimeFormat, warnings, info), md, nameFormats, warnings)
        }

        // ---- 7. generic binary fallback ------------------------------------------------------
        val generic = nameFormats.firstOrNull { it.id == "binary" }
        val fallback = if (generic != null) {
            DetectionResult(generic, DetectionStatus.UNKNOWN, 0.5, DetectionMethod.EXTENSION, null, info, warnings)
        } else {
            val named = nameFormats.filter { it.id != "binary" }
            if (named.isNotEmpty()) {
                warnings += "The name suggests ${named.joinToString(" / ") { it.displayName }}, but no matching signature was found; showing it as unknown binary data"
            } else if (mimeFormat != null) {
                warnings += "The provider declares ${mimeFormat.displayName}, but no matching signature was found"
            }
            DetectionResult(FormatRegistry.UNKNOWN_BINARY, DetectionStatus.UNKNOWN, 0.2, DetectionMethod.FALLBACK, null, info, warnings)
        }
        return finish(fallback, md, nameFormats, warnings)
    }

    // ---------------------------------------------------------------------------------------

    private fun fromValidSignature(
        valid: List<SignatureMatch>,
        input: DetectionInput,
        nameFormats: List<FileFormat>,
        mimeFormat: FileFormat?,
        warnings: MutableList<String>,
        info: MutableMap<String, String>,
    ): DetectionResult {
        val topBits = valid.maxOf { it.rule.fixedBits }
        val top = valid.filter { it.rule.fixedBits == topBits }
        val distinct = top.map { it.formatId }.distinct()
        val primary = top.first()
        val base = FormatRegistry.require(primary.formatId)
        info["signature"] = primary.formatId

        val refinement = FormatRefiner.refine(base, input.head, input.zip, nameFormats, mimeFormat)
        val format = refinement.format
        refinement.note?.let { warnings += it }
        val extAgrees = nameFormats.any { sameFormat(it.id, format.id) }

        var status: DetectionStatus
        var confidence: Double
        when {
            distinct.size > 1 -> {
                status = DetectionStatus.AMBIGUOUS; confidence = 0.5
                info["candidates"] = distinct.joinToString(",")
            }
            refinement.evidence == RefineEvidence.AMBIGUOUS -> { status = DetectionStatus.AMBIGUOUS; confidence = 0.6 }
            refinement.evidence == RefineEvidence.HINT_ONLY -> { status = DetectionStatus.PROBABLE; confidence = 0.75 }
            primary.isStrong -> { status = DetectionStatus.KNOWN; confidence = if (extAgrees) 0.99 else 0.97 }
            extAgrees -> { status = DetectionStatus.KNOWN; confidence = 0.93 }
            else -> { status = DetectionStatus.PROBABLE; confidence = 0.7 }
        }

        val zip = input.zip
        if (base.id == "zip" && zip != null) {
            info["zip.entries"] = zip.entryCount.toString()
            if (zip.problem != null) {
                warnings += zip.problem
                status = DetectionStatus.CORRUPTED; confidence = 0.6
            } else if (zip.allFilesEncrypted) {
                status = DetectionStatus.ENCRYPTED
            } else if (zip.encryptedEntryCount > 0) {
                warnings += "${zip.encryptedEntryCount} of ${zip.fileEntryCount} entries are encrypted"
            }
        }
        if (format.id == "pdf" && (input.head.indexOfAscii("/Encrypt") >= 0 || input.tail.indexOfAscii("/Encrypt") >= 0)) {
            status = DetectionStatus.ENCRYPTED
        }
        if (format.identifyOnly && (status == DetectionStatus.KNOWN || status == DetectionStatus.PROBABLE)) {
            status = DetectionStatus.UNSUPPORTED
            warnings += "${format.displayName} is recognised, but this app has no parser for it; showing generic inspection"
        }
        return DetectionResult(format, status, confidence, DetectionMethod.MAGIC_SIGNATURE, null, info, warnings)
    }

    private fun fromInvalidSignature(
        usable: List<SignatureMatch>,
        warnings: MutableList<String>,
        info: MutableMap<String, String>,
    ): DetectionResult {
        val best = usable.maxByOrNull { it.rule.fixedBits }!!
        val reason = (best.validation as? Validation.Invalid)?.reason ?: "The header failed validation"
        warnings += reason
        info["signature"] = best.formatId
        return DetectionResult(
            FormatRegistry.require(best.formatId), DetectionStatus.CORRUPTED, 0.5, DetectionMethod.MAGIC_SIGNATURE, null, info, warnings,
        )
    }

    private fun fromText(
        input: DetectionInput,
        enc: TextEncodingInfo,
        nameFormats: List<FileFormat>,
        mimeFormat: FileFormat?,
        warnings: MutableList<String>,
        info: MutableMap<String, String>,
    ): DetectionResult {
        val text = decode(input.head, enc)
        val hint = TextSniffer.sniff(text)?.let { FormatRegistry.byId(it) }
        val extFmt = nameFormats.firstOrNull { it.isTextBased }
        val binaryNamed = nameFormats.firstOrNull { !it.isTextBased && it.id != "binary" }
        if (extFmt == null && binaryNamed != null) {
            warnings += "The name suggests ${binaryNamed.displayName}, but the content is text"
        }

        fun result(f: FileFormat, s: DetectionStatus, c: Double, m: DetectionMethod = DetectionMethod.TEXT_ANALYSIS) =
            DetectionResult(f, s, c, m, enc, info, warnings)

        if (hint != null) info["content-hint"] = hint.id
        return when {
            extFmt != null && hint != null && extFmt.id == hint.id -> result(extFmt, DetectionStatus.KNOWN, 0.98)
            hint != null && (extFmt == null || extFmt.isGenericText) -> result(hint, DetectionStatus.PROBABLE, 0.8)
            hint != null && extFmt != null && (extFmt.id to hint.id) in textRefinements -> result(hint, DetectionStatus.KNOWN, 0.95)
            hint != null && extFmt != null && (hint.id to extFmt.id) in textRefinements -> result(extFmt, DetectionStatus.KNOWN, 0.92)
            hint != null && extFmt != null -> {
                warnings += "The extension suggests ${extFmt.displayName}, but the content looks like ${hint.displayName}"
                result(extFmt, if (extFmt.category == ContentCategory.TEXT) DetectionStatus.KNOWN else DetectionStatus.PROBABLE, 0.6)
            }
            extFmt != null -> {
                val problem = sanityProblem(extFmt, text)
                if (problem != null) {
                    warnings += problem
                    result(extFmt, DetectionStatus.CORRUPTED, 0.5)
                } else {
                    result(extFmt, DetectionStatus.KNOWN, 0.9, DetectionMethod.EXTENSION)
                }
            }
            mimeFormat != null && mimeFormat.isTextBased && !mimeFormat.isGenericText ->
                result(mimeFormat, DetectionStatus.PROBABLE, 0.6, DetectionMethod.MIME_TYPE)
            else -> result(FormatRegistry.UNKNOWN_TEXT, DetectionStatus.UNKNOWN, 0.6, DetectionMethod.FALLBACK)
        }
    }

    private fun sanityProblem(f: FileFormat, text: String): String? = when (f.id) {
        "json", "gltf" -> if (!TextSniffer.couldBeJson(text)) "The file is named as ${f.displayName} but its content does not look like JSON" else null
        "xml", "svg", "dae" -> if (!text.trimStart().startsWith("<")) "The file is named as ${f.displayName} but does not start with markup" else null
        "html" -> if (!text.contains('<')) "The file is named as HTML but contains no markup" else null
        else -> null
    }

    private fun decode(head: ByteArray, enc: TextEncodingInfo): String {
        val unit = if (enc.name.startsWith("UTF-32")) 4 else if (enc.name.startsWith("UTF-16")) 2 else 1
        var len = minOf(head.size, 8192) - enc.bomLength
        len -= len % unit
        return if (len <= 0) "" else String(head, enc.bomLength, len, Charset.forName(enc.name))
    }

    private fun sameFormat(a: String, b: String): Boolean =
        a == b || equivalentFormats.any { a in it && b in it } ||
            textRefinements.any { (x, y) -> (a == x && b == y) || (a == y && b == x) }

    /** Adds cross-cutting warnings (extension and declared-MIME mismatches) that apply to every path. */
    private fun finish(
        r: DetectionResult,
        md: FileMetadata,
        nameFormats: List<FileFormat>,
        warnings: MutableList<String>,
    ): DetectionResult {
        val f = r.format
        val identified = !f.id.startsWith("unknown") && f.id != "binary" && f.id != "empty"
        val named = nameFormats.filter { it.id != "binary" }
        if (identified && named.isNotEmpty() && named.none { sameFormat(it.id, f.id) } &&
            named.none { it.isGenericText && f.isTextBased }
        ) {
            val shown = md.extension.ifEmpty { md.displayName }
            val msg = "The name ('$shown') suggests ${named.joinToString(" / ") { it.displayName }}, but the content is ${f.displayName}"
            if (warnings.none { it.startsWith("The name") || it.startsWith("The extension suggests") }) warnings += msg
        }
        if (identified && !MimeDetector.isCompatible(md.declaredMimeType, f)) {
            warnings += "The provider declares '${md.declaredMimeType}', which does not match the detected ${f.displayName}"
        }
        return r
    }
}
