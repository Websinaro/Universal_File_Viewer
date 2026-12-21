# Universal File Viewer

Offline-first, **strictly read-only** Android file inspector (Kotlin, Jetpack Compose, native APIs).
Status: **Phases 1-4 (engines) plus a first Compose UI for every engine that exists (text, hex, JSON, XML, CSV/TSV, YAML outline, inspector). The UI was written without access to an Android SDK and has not been compiled yet: see "Verification status".**

## Modules

| Module | Type | Contents |
|---|---|---|
| `:core` | Kotlin/JVM (no Android) | `core.fileaccess` (ByteSource, SafeByteReader, limits, exceptions), `core.metadata` (FileMetadataExtractor), `core.common`, `domain.*` (FileRepository, OpenFileUseCase). Tested on the host JVM. |
| `:app` | Android application | SAF integration (`data.fileaccess`), Compose UI (`features.*`, `ui.*`), recent files and settings stores. |

Phase 3 added `core.signatures`, `core.detection`, `core.mime`, `core.encoding`, `core.classification`, `core.previewresolver`. Planned: one module per preview engine (`engines:text`, `engines:hex`, ...). The detection engine will stay free of Compose.

## Read-only guarantees

* `ByteSource` has no write/delete/rename API; the only descriptor mode ever requested is `"r"` (`ReadOnlyAccess.MODE`).
* Files are picked with `ACTION_OPEN_DOCUMENT` requesting only `FLAG_GRANT_READ_URI_PERMISSION`.
* The manifest declares **no permissions** (no storage, no internet, no install). `ManifestSecurityTest` enforces it.
* File names from providers are sanitised (path parts, control and bidi-override characters, length).
* Every read is bounded (default 16 MiB per call) and the suspend variants have timeouts and are cancellable.

## Build and test

```
./gradlew :core:test            # JVM unit tests for the engine foundation
./gradlew :app:testDebugUnitTest # manifest security test
./gradlew :app:connectedDebugAndroidTest  # needs a device/emulator
./gradlew :app:assembleDebug
```

`gradle.properties` and `local.properties` are carried over from your template. `android.aapt2FromMavenOverride=/usr/bin/aapt2` and `sdk.dir=/opt/android_sdk` are machine-specific: remove or change them if your machine differs.

## minSdk

26 (Android 8.0). 24 would reach marginally more old devices; 26 avoids desugaring/shims for `java.nio` and gives a mature SAF stack. Revisit if needed.

## Detection engine (Phase 3)

`UniversalFileAnalyzer.analyze(...)` reads at most 64 KiB from the start, 4 KiB from the end (and a ZIP central directory of at most 4 MiB), then:

1. matches the signature database (masks, offsets, windows, multi-part) and runs a format validator on every match;
2. refines container formats from their contents (ZIP -> DOCX/XLSX/PPTX/ODT/APK/JAR, Ogg -> Opus, EBML -> WebM), using extension/MIME only as clearly-labelled hints;
3. checks binary structure for formats without magic (binary STL, 3DS, old TAR);
4. classifies text (BOM/UTF-8/UTF-16 detection) and sniffs content (JSON, XML, SVG, HTML, shebangs, glTF, OBJ, ...);
5. uses extension and declared MIME only as supporting evidence; contradictions become warnings, never overrides.

The result (`DetectedFileInfo`) carries a status (KNOWN, PROBABLE, UNKNOWN, CORRUPTED, UNSUPPORTED, ENCRYPTED, AMBIGUOUS), a confidence, the method used and warnings. `PreviewResolver` then maps it to a viewer through a strategy list, degrading to the text/hex fallbacks while a dedicated engine does not exist yet (`intendedPreview` keeps the ideal viewer).

## Text and binary engines (Phase 4)

All in `:core` under `com.universalfileviewer.engines.*` (no UI yet):

| Engine | What it does |
|---|---|
| `hex.HexViewerEngine` | Paged hex rows (4-64 bytes/row), jump to offset, hex/ASCII search (forward/backward), only reads requested rows. |
| `core.search.ByteSearcher` | Chunked, bounded, resumable search (`LimitReached` + resume offset), alignment for UTF-16/32, ASCII case folding. |
| `text.TextDocument` | Windowed line access for any size: sparse line index built incrementally, UTF-8/ASCII/8-bit/UTF-16/32, long lines cut, line/column <-> offset, search. |
| `text.Highlighters` | Line-based highlighting for ~30 languages/formats plus markup and diff; state carried across lines. |
| `structured.JsonParser/Formatter/Search` | Strict JSON tree with depth/node/size limits, pretty print, search, array paging. |
| `structured.XmlParser/Formatter` | Safe viewing parser: no DTD, custom entities or external resources are ever expanded. |
| `structured.CsvTable` | Quote-aware paged CSV/TSV with delimiter detection and header guess (ASCII-compatible encodings). |
| `structured.YamlOutline` | **Partial**: key outline by indentation only, not a YAML parser. |
| `fallback.FallbackInspector` | Entropy, byte histogram, printable/NUL ratios, `strings`, header hex for unknown files. |

`PreviewResolver.TEXT_AND_BINARY_ENGINES` lists the viewers whose engines exist; the default stays fallback-only until the UI screens exist (Phase 10).

## Verification status

The sandbox this was written in had no Kotlin compiler, Gradle, Android SDK or network, so **no code or test has been compiled or run**. First step on your machine: `./gradlew :core:test`, then fix whatever the compiler reports.


## User interface

Single-activity Jetpack Compose app (Material 3, developer-tool palette, light/dark/system theme). Only viewers whose engines exist are wired in `AppContainer`
(`PreviewResolver.TEXT_AND_BINARY_ENGINES`), so images, documents, media, archives, executables and 3D files are *identified* but open in the hex view with an
explanatory banner instead of a fake preview.

| Screen | What it does |
|---|---|
| Home | Open button, last 3 recent files, honest list of what can be viewed now. |
| Open | System picker (`ACTION_OPEN_DOCUMENT`, read grant only) with MIME filters. Also handles "Open with" (`ACTION_VIEW`, `content://`). |
| Recent | Filter, reopen, remove, clear. Persistable read grants are taken and released with the list. |
| Preview workspace | Tabs: primary viewer, Hex, Text (binary files that decode as text), Inspect, Info. |
| Settings | Theme, system colours (Android 12+), font size, word wrap, line numbers, hex bytes per row, recent list size. |

Viewers (all windowed, only visible rows are read, so file size does not matter):
text (highlighting, line numbers, wrap, search, go to line:column), hex (offset, hex, ASCII, bytes per row, hex/ASCII search, go to offset, position slider),
JSON (tree with paged arrays, formatted, key/value search), XML (tree, formatted), CSV/TSV (paged table, delimiter and header detection, row inspector, go to row),
images (decoded by Android: zoom, pan, checkerboard for transparency, large images down-sampled, GIF first frame only), Office documents (DOCX, XLSX, PPTX, ODT, ODS, ODP: text, tables, sheets, slide text; bounded XML parsing; no layout or images; legacy DOC/XLS/PPT and RTF are identified only), PDF (Android PdfRenderer; the file is re-opened read-only by URI because the renderer needs a seekable descriptor; no text search, no encrypted PDFs), audio and video (platform MediaPlayer reading through the read-only reader, so no copy is made; supported codecs depend on the device), executables (PE, ELF, DEX, Java class, WebAssembly: header fields and section table, jump to hex; never executed), archives (ZIP/JAR/APK/TAR: folder browsing, bounded in-memory entry preview, never extracted; ZIP64, RAR, 7z, gzip, bzip2, xz are identified only), YAML (key outline only, not a full parse), Inspector (entropy, byte statistics, header bytes, extracted strings that jump to the hex offset), Info (detection result, encoding, warnings).

## Verification status (UI)

The UI code was written against Compose BOM 2024.04.01 / Material 3 1.2.1 without a local Android SDK, so it has **not been compiled or run**. CI (`Build.yml`) is the first real build.
`app/src/test/.../FormattingTest.kt` covers the pure helpers (sizes, offset and line parsing, JSON path splitting) and runs with `./gradlew :app:testDebugUnitTest`.
