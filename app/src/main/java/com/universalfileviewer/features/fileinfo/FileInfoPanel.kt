package com.universalfileviewer.features.fileinfo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.universalfileviewer.core.detection.DetectedFileInfo
import com.universalfileviewer.core.detection.DetectionMethod
import com.universalfileviewer.core.detection.PreviewType
import com.universalfileviewer.core.metadata.FileMetadata
import com.universalfileviewer.ui.components.KeyValueRow
import com.universalfileviewer.ui.components.Pill
import com.universalfileviewer.ui.components.SectionCard
import com.universalfileviewer.ui.components.statusColor
import com.universalfileviewer.ui.components.statusLabel
import com.universalfileviewer.ui.theme.AppTheme
import com.universalfileviewer.ui.util.formatBytes
import com.universalfileviewer.ui.util.formatBytesExact
import com.universalfileviewer.ui.util.formatDateTime
import com.universalfileviewer.ui.util.formatPercent

fun previewTypeLabel(t: PreviewType): String = when (t) {
    PreviewType.TEXT -> "Text viewer"
    PreviewType.JSON_TREE -> "JSON viewer"
    PreviewType.XML_TREE -> "XML viewer"
    PreviewType.YAML -> "YAML outline"
    PreviewType.TABLE -> "Table viewer"
    PreviewType.IMAGE -> "Image viewer"
    PreviewType.SVG -> "SVG viewer"
    PreviewType.PDF -> "PDF viewer"
    PreviewType.OFFICE_DOCUMENT -> "Document viewer"
    PreviewType.SPREADSHEET -> "Spreadsheet viewer"
    PreviewType.PRESENTATION -> "Presentation viewer"
    PreviewType.AUDIO -> "Audio player"
    PreviewType.VIDEO -> "Video player"
    PreviewType.ARCHIVE -> "Archive browser"
    PreviewType.MODEL_3D -> "3D model viewer"
    PreviewType.EXECUTABLE_INSPECTOR -> "Executable inspector"
    PreviewType.HEX, PreviewType.FALLBACK_HEX -> "Hex viewer"
    PreviewType.FALLBACK_TEXT -> "Text viewer"
}

private fun methodLabel(m: DetectionMethod) = when (m) {
    DetectionMethod.MAGIC_SIGNATURE -> "Magic bytes"
    DetectionMethod.BINARY_STRUCTURE -> "Binary structure"
    DetectionMethod.TEXT_ANALYSIS -> "Text analysis"
    DetectionMethod.MIME_TYPE -> "MIME type (hint)"
    DetectionMethod.EXTENSION -> "File extension (hint)"
    DetectionMethod.FALLBACK -> "Fallback"
}

/** Everything the detection engine learned about a file. Read-only. */
@Composable
fun FileInfoPanel(info: DetectedFileInfo, metadata: FileMetadata, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard("Detected format") {
            Text(info.detectedFormat.displayName, style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill(statusLabel(info.status), statusColor(info.status))
                Text(formatPercent(info.confidence) + " confidence", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LinearProgressIndicator(progress = { info.confidence.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            KeyValueRow("Category", info.contentCategory.name.lowercase().replace('_', ' '))
            KeyValueRow("Detected by", methodLabel(info.detectionMethod))
            info.detectedFormat.mimeType?.let { KeyValueRow("MIME type", it, mono = true) }
            KeyValueRow("Viewer used", previewTypeLabel(info.previewType))
            if (info.intendedPreview != info.previewType) {
                KeyValueRow("Ideal viewer", previewTypeLabel(info.intendedPreview) + " (not built yet)")
            }
        }

        SectionCard("File") {
            KeyValueRow("Name", metadata.displayName)
            KeyValueRow("Extension", if (metadata.extension.isEmpty()) "none" else metadata.extensions.joinToString(".", prefix = "."))
            KeyValueRow("Size", formatBytes(info.fileSize))
            KeyValueRow("Exact size", formatBytesExact(info.fileSize))
            KeyValueRow("Declared MIME", info.mimeType ?: "not provided", mono = info.mimeType != null)
            metadata.lastModifiedMillis?.let { KeyValueRow("Modified", formatDateTime(it)) }
            if (metadata.isHidden) KeyValueRow("Hidden", "Yes (name starts with a dot)")
        }

        info.encoding?.let { enc ->
            SectionCard("Text encoding") {
                KeyValueRow("Encoding", enc.name)
                KeyValueRow("Byte order mark", if (enc.hasBom) "Yes (${enc.bomLength} bytes)" else "No")
                KeyValueRow("Confidence", formatPercent(enc.confidence))
            }
        }

        if (info.metadata.isNotEmpty()) {
            SectionCard("Format details") {
                for ((k, v) in info.metadata) KeyValueRow(k, v)
            }
        }

        if (info.warnings.isNotEmpty()) {
            SectionCard("Warnings (${info.warnings.size})") {
                for (w in info.warnings) {
                    Text("• $w", style = MaterialTheme.typography.bodyMedium, color = AppTheme.code.warning)
                }
            }
        }

        SectionCard("Read-only") {
            Text(
                "This file is opened with read-only access. Nothing is modified, executed, installed or extracted, and no data leaves your device.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
