@file:OptIn(ExperimentalMaterial3Api::class)

package com.universalfileviewer.features.preview

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.universalfileviewer.core.detection.DetectionStatus
import com.universalfileviewer.data.settings.AppSettings
import com.universalfileviewer.features.fileinfo.FileInfoPanel
import com.universalfileviewer.features.fileinfo.previewTypeLabel
import com.universalfileviewer.ui.components.NoticeBanner
import com.universalfileviewer.ui.components.Pill
import com.universalfileviewer.ui.components.statusColor
import com.universalfileviewer.ui.components.statusLabel
import com.universalfileviewer.ui.theme.AppTheme
import com.universalfileviewer.ui.util.formatBytes

/** The universal preview workspace: picks the right viewer for the detected format. */
@Composable
fun PreviewScreen(session: PreviewSession, settings: AppSettings, onClose: () -> Unit) {
    BackHandler { if (session.fullscreen) session.fullscreen = false else onClose() }
    val info = session.info
    val tab = session.selectedTab

    Scaffold(
        topBar = {
            if (!session.fullscreen) Column {
                TopAppBar(
                    title = {
                        Column {
                            Text(info.filename, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${info.detectedFormat.displayName} · ${formatBytes(info.fileSize)}",
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Pill(statusLabel(info.status), statusColor(info.status))
                            }
                        }
                    },
                    actions = { androidx.compose.material3.TextButton({ session.fullscreen = true }) { Text("Full view") } },
                    navigationIcon = {
                        IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close file") }
                    },
                )
                ScrollableTabRow(selectedTabIndex = session.tabs.indexOf(tab).coerceAtLeast(0), edgePadding = 8.dp) {
                    for (t in session.tabs) {
                        val label = if (t == WorkspaceTab.VIEW) session.primary.label else t.label
                        Tab(selected = t == tab, onClick = { session.selectedTab = t }, text = { Text(label) })
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (tab != WorkspaceTab.INFO && !session.fullscreen) Notices(session)
            if (session.fullscreen && session.primary != ViewerKind.VIDEO) androidx.compose.material3.TextButton({ session.fullscreen = false }) { Text("Minimize") }
            when (tab) {
                WorkspaceTab.VIEW -> PrimaryViewer(session, settings, Modifier.weight(1f))
                WorkspaceTab.HEX -> HexViewer(session, settings, Modifier.weight(1f))
                WorkspaceTab.TEXT -> TextViewer(session, settings, Modifier.weight(1f))
                WorkspaceTab.INSPECT -> InspectorViewer(session, Modifier.weight(1f))
                WorkspaceTab.INFO -> FileInfoPanel(info, session.metadata, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PrimaryViewer(session: PreviewSession, settings: AppSettings, modifier: Modifier) {
    when (session.primary) {
        ViewerKind.TEXT -> TextViewer(session, settings, modifier)
        ViewerKind.IMAGE -> ImageViewer(session, modifier)
        ViewerKind.ARCHIVE -> ArchiveViewer(session, modifier)
        ViewerKind.EXECUTABLE -> ExecutableViewer(session, modifier)
        ViewerKind.PDF -> PdfViewer(session, modifier)
        ViewerKind.OFFICE -> OfficeViewer(session, modifier)
        ViewerKind.AUDIO -> MediaViewer(session, video = false, modifier = modifier)
        ViewerKind.VIDEO -> MediaViewer(session, video = true, modifier = modifier)
        ViewerKind.JSON -> JsonViewer(session, settings, modifier)
        ViewerKind.XML -> XmlViewer(session, settings, modifier)
        ViewerKind.YAML -> YamlViewer(session, settings, modifier)
        ViewerKind.TABLE -> TableViewer(session, settings, modifier)
        ViewerKind.MODEL -> ModelViewer(session, modifier)
        ViewerKind.HEX -> HexViewer(session, settings, modifier)
    }
}

/** Honest notices: why this viewer was chosen when it is not the ideal one, and problems with the file. */
@Composable
private fun Notices(session: PreviewSession) {
    val info = session.info
    val warn = AppTheme.code.warning
    Column {
        if (info.intendedPreview != info.previewType && info.status != DetectionStatus.CORRUPTED && info.status != DetectionStatus.ENCRYPTED) {
            NoticeBanner(
                "Recognised as ${info.detectedFormat.displayName}. The ${previewTypeLabel(info.intendedPreview).lowercase()} is not built yet, so this is shown with the ${previewTypeLabel(info.previewType).lowercase()}.",
                MaterialTheme.colorScheme.primary,
            )
        }
        session.unsupportedNote?.let { NoticeBanner(it, MaterialTheme.colorScheme.primary) }
        when (info.status) {
            DetectionStatus.CORRUPTED -> NoticeBanner("This file looks like ${info.detectedFormat.displayName} but its structure is damaged. Showing the raw content.", MaterialTheme.colorScheme.error)
            DetectionStatus.ENCRYPTED -> NoticeBanner("The content is encrypted, so it is shown as raw bytes.", warn)
            DetectionStatus.AMBIGUOUS -> NoticeBanner("Several formats fit equally well. Treat the detected format as a guess.", warn)
            else -> {}
        }
        if (info.warnings.isNotEmpty()) {
            NoticeBanner("${info.warnings.size} warning${if (info.warnings.size == 1) "" else "s"}: ${info.warnings.first()}", warn)
        }
        if (info.intendedPreview != info.previewType || info.warnings.isNotEmpty() || info.status != DetectionStatus.KNOWN) HorizontalDivider()
    }
}
