package com.universalfileviewer

import android.app.Application
import com.universalfileviewer.core.detection.PreviewType
import com.universalfileviewer.core.detection.UniversalFileAnalyzer
import com.universalfileviewer.core.previewresolver.PreviewResolver
import com.universalfileviewer.data.fileaccess.ContentUriFileRepository
import com.universalfileviewer.data.recent.RecentFilesStore
import com.universalfileviewer.data.settings.SettingsStore
import com.universalfileviewer.domain.usecases.OpenFileUseCase

/** Hand-written dependency container (no DI framework needed at this size). */
class AppContainer(app: Application) {
    val repository = ContentUriFileRepository(app)
    val openFile = OpenFileUseCase(repository)

    /**
     * Only the viewers that really exist are listed here, so the resolver degrades everything
     * else (images, documents, media, ...) to hex/text instead of promising a viewer that is not built.
     */
    val analyzer = UniversalFileAnalyzer(PreviewResolver(PreviewResolver.TEXT_AND_BINARY_ENGINES + com.universalfileviewer.core.detection.PreviewType.MODEL_3D + setOf(PreviewType.IMAGE, PreviewType.ARCHIVE, PreviewType.EXECUTABLE_INSPECTOR, PreviewType.AUDIO, PreviewType.VIDEO, PreviewType.PDF,
            PreviewType.OFFICE_DOCUMENT, PreviewType.SPREADSHEET, PreviewType.PRESENTATION)))
    val recents = RecentFilesStore(app)
    val settings = SettingsStore(app)
}

class UfvApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
