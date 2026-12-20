package com.universalfileviewer.core.detection

import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import com.universalfileviewer.core.metadata.FileMetadata
import com.universalfileviewer.core.previewresolver.PreviewCandidate
import com.universalfileviewer.core.previewresolver.PreviewResolver
import com.universalfileviewer.core.signatures.SignatureDatabase
import com.universalfileviewer.domain.models.OpenedFile
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout

/**
 * Entry point of the detection engine: reads a bounded head (and tail) of the file, runs the
 * [FormatDetector], and routes the result through the [PreviewResolver].
 *
 * Memory use is bounded by [headBytes] + [tailBytes] (plus a ZIP central directory of at most
 * 4 MiB) regardless of the file size. The file is never executed, extracted or modified.
 */
class UniversalFileAnalyzer(
    private val resolver: PreviewResolver = PreviewResolver(PreviewResolver.FALLBACKS_ONLY),
    private val headBytes: Int = DEFAULT_HEAD_BYTES,
    private val tailBytes: Int = DEFAULT_TAIL_BYTES,
) {
    init {
        require(headBytes >= SignatureDatabase.maxRequiredBytes) {
            "headBytes must cover the longest signature (${SignatureDatabase.maxRequiredBytes})"
        }
        require(tailBytes >= 0)
    }

    /** Blocking analysis; call from a background thread. */
    fun analyzeBlocking(metadata: FileMetadata, reader: SafeByteReader): DetectedFileInfo {
        val size = reader.size
        val head = reader.readFirstBytes(headBytes)
        val sampleIsComplete = if (size != UNKNOWN_SIZE) head.size.toLong() >= size else head.size < headBytes
        val effectiveSize = when {
            size != UNKNOWN_SIZE -> size
            sampleIsComplete -> head.size.toLong()
            else -> Long.MAX_VALUE
        }
        val tail = if (size != UNKNOWN_SIZE && size > head.size && tailBytes > 0) {
            reader.readLastBytes(tailBytes)
        } else {
            ByteArray(0)
        }

        val extraWarnings = ArrayList<String>()
        val zip = if (head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && size != UNKNOWN_SIZE) {
            try {
                ZipInspector.peek(reader)
            } catch (e: IOException) {
                extraWarnings += "The ZIP structure could not be inspected: ${e.message}"
                null
            }
        } else {
            null
        }

        val result = FormatDetector.detect(DetectionInput(metadata, head, tail, effectiveSize, sampleIsComplete, zip))
        val decision = resolver.resolve(PreviewCandidate(result.format, result.status, result.confidence))

        return DetectedFileInfo(
            filename = metadata.displayName,
            extension = metadata.extension,
            fileSize = size,
            mimeType = metadata.declaredMimeType,
            detectedFormat = result.format,
            confidence = result.confidence,
            contentCategory = result.format.category,
            status = result.status,
            encoding = result.encoding,
            previewType = decision.type,
            intendedPreview = decision.intended,
            detectionMethod = result.method,
            metadata = result.metadata,
            warnings = metadata.warnings + extraWarnings + result.warnings,
        )
    }

    /** Cancellable analysis with a timeout; the blocked read is interrupted on cancel/timeout. */
    suspend fun analyze(
        metadata: FileMetadata,
        reader: SafeByteReader,
        timeoutMillis: Long = reader.limits.defaultTimeoutMillis,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): DetectedFileInfo = withTimeout(timeoutMillis) {
        runInterruptible(dispatcher) { analyzeBlocking(metadata, reader) }
    }

    suspend fun analyze(file: OpenedFile): DetectedFileInfo = analyze(file.metadata, file.reader)

    companion object {
        const val DEFAULT_HEAD_BYTES: Int = 64 * 1024
        const val DEFAULT_TAIL_BYTES: Int = 4 * 1024
    }
}
