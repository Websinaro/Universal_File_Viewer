package com.universalfileviewer.data.fileaccess

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.universalfileviewer.core.fileaccess.ByteSource
import com.universalfileviewer.core.fileaccess.FileAccessDeniedException
import com.universalfileviewer.core.fileaccess.FileChannelByteSource
import com.universalfileviewer.core.fileaccess.FileNotAvailableException
import com.universalfileviewer.core.fileaccess.SequentialStreamByteSource
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import com.universalfileviewer.core.metadata.FileMetadata
import com.universalfileviewer.core.metadata.FileMetadataExtractor
import com.universalfileviewer.core.metadata.RawFileInfo
import com.universalfileviewer.domain.models.FileLocation
import com.universalfileviewer.domain.repositories.FileRepository
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [FileRepository] on top of [ContentResolver]. Works with any `content://` URI (SAF document
 * providers, MediaStore, FileProvider) and also `file://` URIs. It never assumes a filesystem
 * path exists and only ever opens descriptors in [ReadOnlyAccess.MODE].
 */
class ContentUriFileRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FileRepository {

    private val appContext = context.applicationContext
    private val resolver: ContentResolver get() = appContext.contentResolver

    override suspend fun describe(location: FileLocation): FileMetadata = withContext(ioDispatcher) {
        FileMetadataExtractor.extract(queryRawInfo(Uri.parse(location.value)))
    }

    override suspend fun open(location: FileLocation, declaredSize: Long): ByteSource =
        withContext(ioDispatcher) { openSource(Uri.parse(location.value), declaredSize) }

    // ---- metadata -------------------------------------------------------------------------

    internal fun queryRawInfo(uri: Uri): RawFileInfo {
        val warnings = mutableListOf<String>()
        var name: String? = null
        var size = UNKNOWN_SIZE
        var mime: String? = null
        var lastModified: Long? = null
        var isDirectory = false

        // 1. Columns every openable provider must support.
        try {
            val cursor = resolver.query(uri, OPENABLE_PROJECTION, null, null, null)
            if (cursor == null && uri.scheme == "file") {
                val f = java.io.File(uri.path.orEmpty())
                name = f.name
                size = f.length()
            } else if (cursor == null) {
                warnings += "The provider returned no metadata; the name and size are guessed"
            } else {
                cursor.use { c ->
                    if (c.moveToFirst()) {
                        val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                        val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                    }
                }
            }
        } catch (e: SecurityException) {
            throw FileAccessDeniedException("No read permission for this file", e)
        } catch (e: RuntimeException) {
            warnings += "Metadata query failed (${e.javaClass.simpleName}); some details may be missing"
        }

        // 2. Extra document columns, only for SAF document URIs.
        if (DocumentsContract.isDocumentUri(appContext, uri)) {
            try {
                resolver.query(uri, DOCUMENT_PROJECTION, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        if (mimeIdx >= 0 && !c.isNull(mimeIdx)) mime = c.getString(mimeIdx)
                        val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                        if (modIdx >= 0 && !c.isNull(modIdx)) lastModified = c.getLong(modIdx)
                        val flagsIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
                        if (flagsIdx >= 0 && !c.isNull(flagsIdx) &&
                            (c.getInt(flagsIdx) and DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT) != 0
                        ) {
                            warnings += "This is a virtual document (for example a cloud-native document); it may not be readable as raw bytes"
                        }
                    }
                }
            } catch (e: SecurityException) {
                throw FileAccessDeniedException("No read permission for this file", e)
            } catch (e: RuntimeException) {
                warnings += "Document details query failed (${e.javaClass.simpleName})"
            }
            isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR
        }

        if (mime == null) {
            try {
                mime = resolver.getType(uri)
            } catch (e: RuntimeException) {
                warnings += "Could not read the provider's MIME type (${e.javaClass.simpleName})"
            }
        }

        return RawFileInfo(
            uri = uri.toString(),
            displayName = name ?: uri.lastPathSegment,
            sizeBytes = size,
            mimeType = mime,
            lastModifiedMillis = lastModified,
            isDirectory = isDirectory,
            warnings = warnings,
        )
    }

    // ---- content --------------------------------------------------------------------------

    internal fun openSource(uri: Uri, declaredSize: Long): ByteSource {
        val opened: ParcelFileDescriptor? = try {
            resolver.openFileDescriptor(uri, ReadOnlyAccess.MODE)
        } catch (e: SecurityException) {
            throw FileAccessDeniedException("Read access to this file was denied or has been revoked", e)
        } catch (e: FileNotFoundException) {
            throw FileNotAvailableException("The file is no longer available", e)
        }
        val pfd = opened ?: throw FileNotAvailableException("The provider could not open this file")

        if (isSeekable(pfd)) {
            val stream = ParcelFileDescriptor.AutoCloseInputStream(pfd) // closing it closes the descriptor
            try {
                val channel = stream.channel
                return FileChannelByteSource(channel, channel.size(), stream)
            } catch (e: IOException) {
                stream.close()
                throw e
            }
        }

        // Pipe-like descriptor (no random access): serve it through a forward-only stream.
        val first = ParcelFileDescriptor.AutoCloseInputStream(pfd)
        return SequentialStreamByteSource(initial = first, size = declaredSize) {
            resolver.openInputStream(uri)
                ?: throw FileNotAvailableException("The provider could not re-open this file")
        }
    }

    private fun isSeekable(pfd: ParcelFileDescriptor): Boolean =
        try {
            Os.lseek(pfd.fileDescriptor, 0L, OsConstants.SEEK_CUR)
            true
        } catch (e: ErrnoException) {
            false // ESPIPE: pipes and sockets cannot seek
        }

    private companion object {
        val OPENABLE_PROJECTION = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val DOCUMENT_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
        )
    }
}
