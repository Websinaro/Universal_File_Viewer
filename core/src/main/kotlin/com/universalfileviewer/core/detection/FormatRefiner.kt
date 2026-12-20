package com.universalfileviewer.core.detection

import com.universalfileviewer.core.common.indexOfAscii
import com.universalfileviewer.core.signatures.FileFormat
import com.universalfileviewer.core.signatures.FormatRegistry

/** How sure a refinement is. */
enum class RefineEvidence { CONTENT, HINT_ONLY, AMBIGUOUS }

class Refinement(val format: FileFormat, val evidence: RefineEvidence, val note: String? = null)

/**
 * Container formats share one signature (ZIP: DOCX, XLSX, APK...; OLE2: DOC, XLS, PPT; Ogg: Vorbis,
 * Opus; EBML: Matroska, WebM). Refinement looks inside the container, or, if that is impossible,
 * falls back to hints (extension, declared MIME) and says so.
 */
object FormatRefiner {

    private val ZIP_FAMILY = setOf("docx", "xlsx", "pptx", "odt", "ods", "odp", "apk", "jar")
    private val OLE2_FAMILY = setOf("doc", "xls", "ppt")

    fun refine(
        base: FileFormat,
        head: ByteArray,
        zip: ZipPeek?,
        extensionFormats: List<FileFormat>,
        mimeFormat: FileFormat?,
    ): Refinement = when (base.id) {
        "zip" -> refineZip(base, zip, extensionFormats)
        "ole2" -> refineOle2(base, extensionFormats, mimeFormat)
        "ogg" -> if (head.indexOfAscii("OpusHead", 0, 128) >= 0) Refinement(FormatRegistry.require("opus"), RefineEvidence.CONTENT) else Refinement(base, RefineEvidence.CONTENT)
        "mkv" -> if (head.indexOfAscii("webm", 0, 64) >= 0) Refinement(FormatRegistry.require("webm"), RefineEvidence.CONTENT) else Refinement(base, RefineEvidence.CONTENT)
        else -> Refinement(base, RefineEvidence.CONTENT)
    }

    private fun refineZip(base: FileFormat, zip: ZipPeek?, ext: List<FileFormat>): Refinement {
        if (zip != null && zip.listingComplete) {
            val names = zip.entryNames.toHashSet()
            val id = when {
                "AndroidManifest.xml" in names && names.any { it.endsWith(".dex") } -> "apk"
                zip.mimetypeEntry == "application/vnd.oasis.opendocument.text" -> "odt"
                zip.mimetypeEntry == "application/vnd.oasis.opendocument.spreadsheet" -> "ods"
                zip.mimetypeEntry == "application/vnd.oasis.opendocument.presentation" -> "odp"
                "[Content_Types].xml" in names && names.any { it.startsWith("word/") } -> "docx"
                "[Content_Types].xml" in names && names.any { it.startsWith("xl/") } -> "xlsx"
                "[Content_Types].xml" in names && names.any { it.startsWith("ppt/") } -> "pptx"
                "META-INF/MANIFEST.MF" in names -> "jar"
                else -> null
            }
            return Refinement(if (id != null) FormatRegistry.require(id) else base, RefineEvidence.CONTENT)
        }
        // The listing is unavailable (ZIP64, huge directory...): trust the extension only as a hint.
        val hinted = ext.firstOrNull { it.id in ZIP_FAMILY }
        return if (hinted != null) {
            Refinement(hinted, RefineEvidence.HINT_ONLY, "The ZIP structure could not be inspected; the format is inferred from the file extension")
        } else {
            Refinement(base, RefineEvidence.CONTENT)
        }
    }

    private fun refineOle2(base: FileFormat, ext: List<FileFormat>, mime: FileFormat?): Refinement {
        val byExt = ext.firstOrNull { it.id in OLE2_FAMILY }
        if (byExt != null) return Refinement(byExt, RefineEvidence.HINT_ONLY, "Legacy Office type chosen from the file extension; the OLE2 streams were not inspected")
        if (mime != null && mime.id in OLE2_FAMILY) return Refinement(mime, RefineEvidence.HINT_ONLY, "Legacy Office type chosen from the declared MIME type")
        return Refinement(base, RefineEvidence.AMBIGUOUS, "An OLE2 container can be a DOC, XLS, PPT or other legacy Office file; nothing here says which")
    }
}
