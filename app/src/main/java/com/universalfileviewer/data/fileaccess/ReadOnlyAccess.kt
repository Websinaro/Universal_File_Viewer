package com.universalfileviewer.data.fileaccess

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract

/** The only access mode this application ever requests from a content provider. */
object ReadOnlyAccess {
    const val MODE = "r"
}

/**
 * System document picker (Storage Access Framework, `ACTION_OPEN_DOCUMENT`) that asks for
 * **read** permission only. No storage permission is needed in the manifest.
 *
 * Input: the MIME types to offer (pass a single wildcard MIME type to offer every file).
 * Output: the selected `content://` URI, or null if the user cancelled.
 */
class OpenDocumentReadOnly : ActivityResultContract<Array<String>, Uri?>() {

    override fun createIntent(context: Context, input: Array<String>): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, input)
            // Read only: deliberately no FLAG_GRANT_WRITE_URI_PERMISSION.
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
}

/** Result of trying to keep access to a picked file across app restarts (needed for "recent files"). */
sealed interface PersistResult {
    data object Persisted : PersistResult
    /** The provider does not offer persistable grants; access lasts only until the app process ends. */
    data class NotPersistable(val reason: String) : PersistResult
}

object UriPermissions {
    /** Requests a persistable **read-only** grant for [uri]. Never requests write access. */
    fun persistRead(resolver: ContentResolver, uri: Uri): PersistResult =
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            PersistResult.Persisted
        } catch (e: SecurityException) {
            PersistResult.NotPersistable(e.message ?: "provider refused a persistable grant")
        }

    fun releaseRead(resolver: ContentResolver, uri: Uri) {
        try {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            // Nothing was persisted for this URI; there is nothing to release.
        }
    }
}
