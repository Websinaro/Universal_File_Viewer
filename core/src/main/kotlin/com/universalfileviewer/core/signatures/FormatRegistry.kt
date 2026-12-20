package com.universalfileviewer.core.signatures

import com.universalfileviewer.core.detection.ContentCategory
import com.universalfileviewer.core.detection.ContentCategory.ARCHIVE
import com.universalfileviewer.core.detection.ContentCategory.AUDIO
import com.universalfileviewer.core.detection.ContentCategory.BINARY
import com.universalfileviewer.core.detection.ContentCategory.DATABASE
import com.universalfileviewer.core.detection.ContentCategory.DOCUMENT
import com.universalfileviewer.core.detection.ContentCategory.EMPTY
import com.universalfileviewer.core.detection.ContentCategory.EXECUTABLE
import com.universalfileviewer.core.detection.ContentCategory.IMAGE
import com.universalfileviewer.core.detection.ContentCategory.MODEL_3D
import com.universalfileviewer.core.detection.ContentCategory.STRUCTURED_DATA
import com.universalfileviewer.core.detection.ContentCategory.TEXT
import com.universalfileviewer.core.detection.ContentCategory.VIDEO
import com.universalfileviewer.core.detection.PreviewType
import java.util.Locale

/**
 * A file format known to the application. [preview] is the viewer the format *should* get;
 * whether that viewer is installed is the PreviewResolver's concern.
 */
data class FileFormat(
    val id: String,
    val displayName: String,
    val mimeType: String?,
    val category: ContentCategory,
    val preview: PreviewType,
    val extensions: List<String> = emptyList(),
    /** Exact (lower-case) file names such as "dockerfile". */
    val fileNames: List<String> = emptyList(),
    /** Content is human-readable text, so it may be recognised by text analysis. */
    val isTextBased: Boolean = false,
    /** A catch-all text format (.txt, .log) that a more specific content hint may override. */
    val isGenericText: Boolean = false,
    /** Recognised for identification only; there is no parser/viewer planned. Yields UNSUPPORTED. */
    val identifyOnly: Boolean = false,
)

object FormatRegistry {

    private fun f(
        id: String,
        name: String,
        mime: String?,
        cat: ContentCategory,
        preview: PreviewType,
        vararg ext: String,
        names: List<String> = emptyList(),
        text: Boolean = false,
        generic: Boolean = false,
        identifyOnly: Boolean = false,
    ) = FileFormat(id, name, mime, cat, preview, ext.toList(), names, text, generic, identifyOnly)

    private fun code(id: String, name: String, mime: String, vararg ext: String, names: List<String> = emptyList()) =
        f(id, name, mime, TEXT, PreviewType.TEXT, *ext, names = names, text = true)

    val all: List<FileFormat> = listOf(
        // ---- generic ----
        f("empty", "Empty file", null, EMPTY, PreviewType.FALLBACK_TEXT),
        f("binary", "Binary data", "application/octet-stream", BINARY, PreviewType.HEX, "bin", "dat", "raw", "mnt"),
        f("unknown-binary", "Unknown binary", "application/octet-stream", BINARY, PreviewType.FALLBACK_HEX),
        f("unknown-text", "Unknown text", "text/plain", TEXT, PreviewType.FALLBACK_TEXT, text = true),

        // ---- images ----
        f("png", "PNG image", "image/png", IMAGE, PreviewType.IMAGE, "png"),
        f("jpeg", "JPEG image", "image/jpeg", IMAGE, PreviewType.IMAGE, "jpg", "jpeg", "jpe", "jfif"),
        f("gif", "GIF image", "image/gif", IMAGE, PreviewType.IMAGE, "gif"),
        f("webp", "WebP image", "image/webp", IMAGE, PreviewType.IMAGE, "webp"),
        f("bmp", "BMP image", "image/bmp", IMAGE, PreviewType.IMAGE, "bmp", "dib"),
        f("tiff", "TIFF image", "image/tiff", IMAGE, PreviewType.IMAGE, "tif", "tiff"),
        f("ico", "Windows icon", "image/x-icon", IMAGE, PreviewType.IMAGE, "ico"),
        f("svg", "SVG image", "image/svg+xml", IMAGE, PreviewType.SVG, "svg", text = true),
        f("heic", "HEIC image", "image/heic", IMAGE, PreviewType.IMAGE, "heic"),
        f("heif", "HEIF image", "image/heif", IMAGE, PreviewType.IMAGE, "heif"),
        f("avif", "AVIF image", "image/avif", IMAGE, PreviewType.IMAGE, "avif"),

        // ---- documents ----
        f("pdf", "PDF document", "application/pdf", DOCUMENT, PreviewType.PDF, "pdf"),
        f("docx", "Word document (DOCX)", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", DOCUMENT, PreviewType.OFFICE_DOCUMENT, "docx"),
        f("xlsx", "Excel workbook (XLSX)", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", DOCUMENT, PreviewType.SPREADSHEET, "xlsx"),
        f("pptx", "PowerPoint presentation (PPTX)", "application/vnd.openxmlformats-officedocument.presentationml.presentation", DOCUMENT, PreviewType.PRESENTATION, "pptx"),
        f("odt", "OpenDocument text", "application/vnd.oasis.opendocument.text", DOCUMENT, PreviewType.OFFICE_DOCUMENT, "odt"),
        f("ods", "OpenDocument spreadsheet", "application/vnd.oasis.opendocument.spreadsheet", DOCUMENT, PreviewType.SPREADSHEET, "ods"),
        f("odp", "OpenDocument presentation", "application/vnd.oasis.opendocument.presentation", DOCUMENT, PreviewType.PRESENTATION, "odp"),
        f("rtf", "Rich Text Format", "application/rtf", DOCUMENT, PreviewType.OFFICE_DOCUMENT, "rtf"),
        f("doc", "Word document (legacy DOC)", "application/msword", DOCUMENT, PreviewType.OFFICE_DOCUMENT, "doc"),
        f("xls", "Excel workbook (legacy XLS)", "application/vnd.ms-excel", DOCUMENT, PreviewType.SPREADSHEET, "xls"),
        f("ppt", "PowerPoint presentation (legacy PPT)", "application/vnd.ms-powerpoint", DOCUMENT, PreviewType.PRESENTATION, "ppt"),
        f("ole2", "OLE2 compound file (legacy Office)", "application/x-ole-storage", DOCUMENT, PreviewType.HEX),

        // ---- audio ----
        f("mp3", "MP3 audio", "audio/mpeg", AUDIO, PreviewType.AUDIO, "mp3"),
        f("wav", "WAV audio", "audio/wav", AUDIO, PreviewType.AUDIO, "wav"),
        f("flac", "FLAC audio", "audio/flac", AUDIO, PreviewType.AUDIO, "flac"),
        f("ogg", "Ogg audio", "audio/ogg", AUDIO, PreviewType.AUDIO, "ogg", "oga"),
        f("opus", "Opus audio", "audio/opus", AUDIO, PreviewType.AUDIO, "opus"),
        f("m4a", "M4A audio", "audio/mp4", AUDIO, PreviewType.AUDIO, "m4a", "m4b"),
        f("aac", "AAC audio (ADTS)", "audio/aac", AUDIO, PreviewType.AUDIO, "aac"),
        f("aiff", "AIFF audio", "audio/aiff", AUDIO, PreviewType.AUDIO, "aiff", "aif", "aifc"),
        f("midi", "MIDI sequence", "audio/midi", AUDIO, PreviewType.AUDIO, "mid", "midi"),

        // ---- video ----
        f("mp4", "MP4 video", "video/mp4", VIDEO, PreviewType.VIDEO, "mp4", "m4v"),
        f("mkv", "Matroska video", "video/x-matroska", VIDEO, PreviewType.VIDEO, "mkv"),
        f("webm", "WebM video", "video/webm", VIDEO, PreviewType.VIDEO, "webm"),
        f("avi", "AVI video", "video/x-msvideo", VIDEO, PreviewType.VIDEO, "avi"),
        f("mov", "QuickTime video", "video/quicktime", VIDEO, PreviewType.VIDEO, "mov", "qt"),
        f("3gp", "3GP video", "video/3gpp", VIDEO, PreviewType.VIDEO, "3gp", "3g2"),
        f("mpeg", "MPEG video", "video/mpeg", VIDEO, PreviewType.VIDEO, "mpeg", "mpg", "mpe"),

        // ---- archives ----
        f("zip", "ZIP archive", "application/zip", ARCHIVE, PreviewType.ARCHIVE, "zip"),
        f("rar", "RAR archive", "application/vnd.rar", ARCHIVE, PreviewType.ARCHIVE, "rar"),
        f("7z", "7-Zip archive", "application/x-7z-compressed", ARCHIVE, PreviewType.ARCHIVE, "7z"),
        f("tar", "TAR archive", "application/x-tar", ARCHIVE, PreviewType.ARCHIVE, "tar"),
        f("gz", "Gzip compressed data", "application/gzip", ARCHIVE, PreviewType.ARCHIVE, "gz", "tgz"),
        f("bz2", "Bzip2 compressed data", "application/x-bzip2", ARCHIVE, PreviewType.ARCHIVE, "bz2"),
        f("xz", "XZ compressed data", "application/x-xz", ARCHIVE, PreviewType.ARCHIVE, "xz"),

        // ---- executables and system formats ----
        f("pe", "Windows executable (PE)", "application/vnd.microsoft.portable-executable", EXECUTABLE, PreviewType.EXECUTABLE_INSPECTOR, "exe", "dll", "sys", "ocx"),
        f("elf", "ELF executable or library", "application/x-elf", EXECUTABLE, PreviewType.EXECUTABLE_INSPECTOR, "elf", "so", "ko"),
        f("macho", "Mach-O executable", "application/x-mach-binary", EXECUTABLE, PreviewType.EXECUTABLE_INSPECTOR, "dylib", identifyOnly = true),
        f("apk", "Android package (APK)", "application/vnd.android.package-archive", EXECUTABLE, PreviewType.ARCHIVE, "apk"),
        f("jar", "Java archive (JAR)", "application/java-archive", EXECUTABLE, PreviewType.ARCHIVE, "jar"),
        f("dex", "Dalvik executable (DEX)", "application/x-dex", EXECUTABLE, PreviewType.EXECUTABLE_INSPECTOR, "dex"),
        f("class", "Java class file", "application/java-vm", EXECUTABLE, PreviewType.EXECUTABLE_INSPECTOR, "class"),
        f("wasm", "WebAssembly module", "application/wasm", EXECUTABLE, PreviewType.EXECUTABLE_INSPECTOR, "wasm"),

        // ---- 3D ----
        f("glb", "glTF binary (GLB)", "model/gltf-binary", MODEL_3D, PreviewType.MODEL_3D, "glb"),
        f("gltf", "glTF (JSON)", "model/gltf+json", MODEL_3D, PreviewType.MODEL_3D, "gltf", text = true),
        f("fbx", "Autodesk FBX", "application/x-fbx", MODEL_3D, PreviewType.MODEL_3D, "fbx", identifyOnly = true),
        f("obj", "Wavefront OBJ", "model/obj", MODEL_3D, PreviewType.MODEL_3D, "obj", text = true),
        f("stl", "STL model", "model/stl", MODEL_3D, PreviewType.MODEL_3D, "stl", text = true),
        f("ply", "PLY model", "model/ply", MODEL_3D, PreviewType.MODEL_3D, "ply"),
        f("3ds", "3D Studio model", "application/x-3ds", MODEL_3D, PreviewType.MODEL_3D, "3ds"),
        f("dae", "COLLADA model", "model/vnd.collada+xml", MODEL_3D, PreviewType.MODEL_3D, "dae", text = true),

        // ---- databases ----
        f("sqlite", "SQLite database", "application/vnd.sqlite3", DATABASE, PreviewType.HEX, "sqlite", "sqlite3", "db", identifyOnly = true),

        // ---- text and structured data ----
        f("txt", "Plain text", "text/plain", TEXT, PreviewType.TEXT, "txt", "text", text = true, generic = true),
        f("log", "Log file", "text/plain", TEXT, PreviewType.TEXT, "log", text = true, generic = true),
        code("md", "Markdown", "text/markdown", "md", "markdown"),
        f("csv", "CSV table", "text/csv", STRUCTURED_DATA, PreviewType.TABLE, "csv", text = true),
        f("tsv", "TSV table", "text/tab-separated-values", STRUCTURED_DATA, PreviewType.TABLE, "tsv", text = true),
        f("json", "JSON", "application/json", STRUCTURED_DATA, PreviewType.JSON_TREE, "json", "geojson", "jsonc", text = true),
        f("xml", "XML", "application/xml", STRUCTURED_DATA, PreviewType.XML_TREE, "xml", "xsd", "xsl", "xslt", text = true),
        f("yaml", "YAML", "application/yaml", STRUCTURED_DATA, PreviewType.YAML, "yaml", "yml", text = true),
        code("html", "HTML", "text/html", "html", "htm", "xhtml"),
        code("css", "CSS", "text/css", "css"),
        code("js", "JavaScript", "text/javascript", "js", "mjs", "cjs"),
        code("ts", "TypeScript", "text/x-typescript", "ts", "mts", "cts"),
        code("jsx", "JSX", "text/jsx", "jsx"),
        code("tsx", "TSX", "text/tsx", "tsx"),
        code("py", "Python", "text/x-python", "py", "pyw"),
        code("java", "Java", "text/x-java-source", "java"),
        code("kotlin", "Kotlin", "text/x-kotlin", "kt", "kts"),
        code("c", "C", "text/x-csrc", "c"),
        code("cpp", "C++", "text/x-c++src", "cpp", "cc", "cxx"),
        code("c-header", "C/C++ header", "text/x-chdr", "h"),
        code("hpp", "C++ header", "text/x-c++hdr", "hpp", "hh", "hxx"),
        code("cs", "C#", "text/x-csharp", "cs"),
        code("go", "Go", "text/x-go", "go"),
        code("rust", "Rust", "text/x-rust", "rs"),
        code("php", "PHP", "application/x-httpd-php", "php"),
        code("sql", "SQL", "application/sql", "sql"),
        code("sh", "Shell script", "application/x-sh", "sh", "bash", "zsh"),
        code("bat", "Batch script", "application/x-bat", "bat", "cmd"),
        code("ps1", "PowerShell", "application/x-powershell", "ps1"),
        code("toml", "TOML", "application/toml", "toml"),
        code("ini", "INI", "text/x-ini", "ini"),
        code("cfg", "Config file", "text/plain", "cfg"),
        code("conf", "Config file", "text/plain", "conf"),
        code("properties", "Java properties", "text/x-java-properties", "properties"),
        code("env", "Environment file", "text/plain", "env", names = listOf(".env")),
        code("diff", "Diff / patch", "text/x-diff", "diff", "patch"),
        code("dockerfile", "Dockerfile", "text/x-dockerfile", names = listOf("dockerfile")),
        code("makefile", "Makefile", "text/x-makefile", names = listOf("makefile", "gnumakefile")),
    )

    private val byId: Map<String, FileFormat> = all.associateBy { it.id }
    private val byExtension: Map<String, List<FileFormat>> =
        all.flatMap { fmt -> fmt.extensions.map { it to fmt } }.groupBy({ it.first }, { it.second })
    private val byFileName: Map<String, FileFormat> =
        all.flatMap { fmt -> fmt.fileNames.map { it to fmt } }.toMap()

    val EMPTY_FILE: FileFormat = require("empty")
    val BINARY_GENERIC: FileFormat = require("binary")
    val UNKNOWN_BINARY: FileFormat = require("unknown-binary")
    val UNKNOWN_TEXT: FileFormat = require("unknown-text")

    fun byId(id: String): FileFormat? = byId[id]

    fun require(id: String): FileFormat = byId[id] ?: error("Format '$id' is not in the registry")

    /** Formats claiming [extension] (no dot, any case). Several formats may share one extension. */
    fun forExtension(extension: String): List<FileFormat> =
        byExtension[extension.lowercase(Locale.ROOT)].orEmpty()

    fun forFileName(name: String): FileFormat? = byFileName[name.lowercase(Locale.ROOT)]
}
