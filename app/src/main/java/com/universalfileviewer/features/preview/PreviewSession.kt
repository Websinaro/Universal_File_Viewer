package com.universalfileviewer.features.preview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.universalfileviewer.core.detection.DetectedFileInfo
import com.universalfileviewer.core.detection.PreviewType
import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.metadata.FileMetadata
import com.universalfileviewer.domain.models.OpenedFile
import com.universalfileviewer.engines.executable.ExecutableInspector
import com.universalfileviewer.engines.office.OfficeExtractor
import com.universalfileviewer.engines.text.TextLayout
import java.io.Closeable

/** Which engine-backed viewer is the primary one for a file. */
private val MODEL_IDS = setOf("glb", "stl", "obj")

enum class ViewerKind(val label: String) {
    TEXT("Text"), IMAGE("Image"), ARCHIVE("Archive"), EXECUTABLE("Header"), AUDIO("Audio"), VIDEO("Video"), PDF("PDF"), OFFICE("Document"), JSON("JSON"), XML("XML"), YAML("YAML"), TABLE("Table"), HEX("Hex"), MODEL("3D"),
}

/** Top-level tabs of the preview workspace. */
enum class WorkspaceTab(val label: String) { VIEW("View"), HEX("Hex"), TEXT("Text"), INSPECT("Inspect"), INFO("Info") }

/**
 * One opened and analysed file plus the cross-viewer UI state (for example "jump to this offset
 * in the hex view"). Closing it releases the read-only file descriptor.
 */
class PreviewSession(val file: OpenedFile, val info: DetectedFileInfo) : Closeable {
    val reader: SafeByteReader get() = file.reader
    val metadata: FileMetadata get() = file.metadata

    val layout: TextLayout = try {
        TextLayout.of(info.encoding)
    } catch (e: IllegalArgumentException) {
        // Unknown or illegal charset name: decode as UTF-8 (lossy) rather than failing.
        TextLayout.UTF8
    }

    /** Archive formats with a real listing parser. RAR, 7z, gzip, bzip2 and xz are identified only. */
    private val listableArchive = info.detectedFormat.id in setOf("zip", "jar", "apk", "tar")

    private val inspectableExecutable = info.detectedFormat.id in ExecutableInspector.SUPPORTED_IDS

    private val readableOffice = info.detectedFormat.id in OfficeExtractor.SUPPORTED_IDS

    /** Set when a viewer exists for the category but not for this particular format. */
    val unsupportedNote: String? =
        when {
            info.previewType == PreviewType.ARCHIVE && !listableArchive ->
                "${info.detectedFormat.displayName} is recognised, but only ZIP, JAR, APK and TAR archives can be listed. Showing raw bytes."
            info.previewType == PreviewType.EXECUTABLE_INSPECTOR && !inspectableExecutable ->
                "${info.detectedFormat.displayName} is recognised, but only PE, ELF, DEX, Java class and WebAssembly headers can be inspected. Showing raw bytes."
            info.previewType in OFFICE_TYPES && !readableOffice ->
                "${info.detectedFormat.displayName} is recognised, but only DOCX, XLSX, PPTX, ODT, ODS and ODP can be read. Legacy binary formats and RTF show raw bytes."
            info.previewType == PreviewType.MODEL_3D && info.detectedFormat.id !in MODEL_IDS ->
                "Only GLB, STL and OBJ can be rendered. Showing raw bytes."
            else -> null
        }

    val primary: ViewerKind = when (info.previewType) {
        PreviewType.OFFICE_DOCUMENT, PreviewType.SPREADSHEET, PreviewType.PRESENTATION -> if (readableOffice) ViewerKind.OFFICE else ViewerKind.HEX
        PreviewType.PDF -> ViewerKind.PDF
        PreviewType.AUDIO -> ViewerKind.AUDIO
        PreviewType.VIDEO -> ViewerKind.VIDEO
        PreviewType.EXECUTABLE_INSPECTOR -> if (inspectableExecutable) ViewerKind.EXECUTABLE else ViewerKind.HEX
        PreviewType.ARCHIVE -> if (listableArchive) ViewerKind.ARCHIVE else ViewerKind.HEX
        PreviewType.TEXT, PreviewType.FALLBACK_TEXT -> ViewerKind.TEXT
        PreviewType.IMAGE -> ViewerKind.IMAGE
        PreviewType.JSON_TREE -> ViewerKind.JSON
        PreviewType.XML_TREE -> ViewerKind.XML
        PreviewType.YAML -> ViewerKind.YAML
        PreviewType.TABLE -> ViewerKind.TABLE
        PreviewType.MODEL_3D -> if (info.detectedFormat.id in MODEL_IDS) ViewerKind.MODEL else ViewerKind.HEX
        else -> ViewerKind.HEX
    }

    /**
     * Binary-viewed files that still decode as text get an extra Text tab. Structured viewers
     * (JSON, XML, YAML, table) have their own "Raw" sub-view, so they do not need one.
     */
    val canShowAsText: Boolean get() = primary != ViewerKind.TEXT

    val tabs: List<WorkspaceTab> = buildList {
        add(WorkspaceTab.VIEW)
        if (primary != ViewerKind.HEX) add(WorkspaceTab.HEX)
        if (canShowAsText) add(WorkspaceTab.TEXT)
        add(WorkspaceTab.INSPECT)
        add(WorkspaceTab.INFO)
    }

    var selectedTab by mutableStateOf(WorkspaceTab.VIEW)

    /** Video full screen: the workspace hides its toolbar and tabs. */
    var sourceUri: android.net.Uri? = null
    var fullscreen by mutableStateOf(false)

    /** Set by other tabs (inspector strings, YAML outline) to make a viewer scroll somewhere. */
    var hexJumpRequest by mutableStateOf<Long?>(null)
    var textJumpLineRequest by mutableStateOf<Long?>(null)

    fun showHexAt(offset: Long) {
        hexJumpRequest = offset
        selectedTab = if (primary == ViewerKind.HEX) WorkspaceTab.VIEW else WorkspaceTab.HEX
    }

    fun showTextAtLine(line: Long) {
        textJumpLineRequest = line
        selectedTab = when {
            primary == ViewerKind.TEXT -> WorkspaceTab.VIEW
            canShowAsText -> WorkspaceTab.TEXT
            else -> selectedTab
        }
    }

    override fun close() = file.close()
}

private val OFFICE_TYPES = setOf(PreviewType.OFFICE_DOCUMENT, PreviewType.SPREADSHEET, PreviewType.PRESENTATION)
