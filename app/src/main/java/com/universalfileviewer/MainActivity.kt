package com.universalfileviewer

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalfileviewer.features.MainViewModel
import com.universalfileviewer.ui.navigation.AppRoot
import com.universalfileviewer.ui.theme.UniversalFileViewerTheme

/**
 * Single activity. Files arrive either from the in-app picker (ACTION_OPEN_DOCUMENT) or from
 * another app via "Open with" (ACTION_VIEW on a content:// URI); both are opened read-only.
 */
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Only handle the launch intent once, not again after rotation.
        if (savedInstanceState == null) handleViewIntent(intent)
        setContent {
            val settings = viewModel.settings.collectAsStateWithLifecycle().value
            UniversalFileViewerTheme(settings.themeMode, settings.dynamicColor) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot(viewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleViewIntent(intent)
    }

    private fun handleViewIntent(intent: Intent?) {
        @Suppress("DEPRECATION")
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)?.takeIf { it.scheme == "content" }
            else -> null
        } ?: return
        viewModel.open(uri, fromPicker = false)
    }
}
