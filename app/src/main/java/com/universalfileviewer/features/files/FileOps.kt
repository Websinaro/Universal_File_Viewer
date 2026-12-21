package com.universalfileviewer.features.files

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.util.zip.ZipEntry
import java.io.OutputStream
import java.io.RandomAccessFile
import net.sf.sevenzipjbinding.*
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import java.util.zip.ZipOutputStream

private const val MAX_EXTRACT = 2L * 1024 * 1024 * 1024

private const val RESERVE = 200L * 1024 * 1024

/** System and standard folders must not be moved, renamed or deleted. */
fun protect(f: File) {
    val path = f.canonicalPath.removePrefix(Environment.getExternalStorageDirectory().canonicalPath).trim('/')
    val standard = setOf("", "Android", "DCIM", "Download", "Pictures", "Music", "Movies", "Documents")
    require(path !in standard && !path.startsWith("Android/")) { "Protected to keep your device and apps working" }
}

/** Refuses work that would leave storage almost full. */
fun needSpace(dir: File, bytes: Long = 0) =
    require(dir.usableSpace - bytes > RESERVE) { "Not enough free storage" }

fun sizeOf(f: File): Long = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

fun compress(source: File) {
    needSpace(source.parentFile!!, sizeOf(source))
    val to = target(source.parentFile!!, source.name + ".zip")
    try {
        ZipOutputStream(to.outputStream().buffered()).use { zip ->
            source.walkTopDown().onFail { _, e -> throw e }.filter { it.isFile }.forEach { f ->
                zip.putNextEntry(ZipEntry(f.relativeTo(source.parentFile!!).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    } catch (e: Exception) { to.delete(); throw e }
}

val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "tz", "bz2", "tbz", "tbz2", "xz", "txz", "iso", "cab", "arj", "lzh", "lzma", "z", "cpio", "wim", "jar", "apk")

private fun <T> open(file: File, use: (IInArchive) -> T): T =
    RandomAccessFile(file, "r").use { raf ->
        val archive = SevenZip.openInArchive(null, RandomAccessFileInStream(raf))
        try { use(archive) } finally { archive.close() }
    }

private fun entryName(a: IInArchive, i: Int, source: File): String =
    (a.getProperty(i, PropID.PATH) as String?).takeUnless { it.isNullOrEmpty() }
        ?: source.nameWithoutExtension.let { if (source.extension.lowercase() in setOf("tgz", "tbz", "tbz2", "txz", "tz")) "$it.tar" else it }

fun entries(file: File): List<String> = open(file) { a ->
    (0 until minOf(a.numberOfItems, 500)).map { entryName(a, it, file) }
}

private fun unpack(source: File, out: File) = open(source) { a ->
    require(a.numberOfItems <= 10_000) { "Too many entries" }
    var total = 0L
    var stream: OutputStream? = null
    var problem: String? = null
    try {
        a.extract(null, false, object : IArchiveExtractCallback {
            override fun setTotal(total: Long) {}
            override fun setCompleted(complete: Long) {}
            override fun prepareOperation(mode: ExtractAskMode) {}
            override fun getStream(index: Int, mode: ExtractAskMode): ISequentialOutStream? {
                if (mode != ExtractAskMode.EXTRACT) return null
                val f = File(out, entryName(a, index, source))
                if (!f.canonicalPath.startsWith(out.canonicalPath + "/")) throw SevenZipException("Unsafe path in archive")
                if (a.getProperty(index, PropID.IS_FOLDER) == true) { f.mkdirs(); return null }
                f.parentFile!!.mkdirs()
                if (f.exists()) throw SevenZipException("Duplicate entry in archive")
                val o = f.outputStream()
                stream = o
                return ISequentialOutStream { data ->
                    total += data.size
                    if (out.usableSpace < RESERVE) throw SevenZipException("Not enough free storage")
                    if (total > MAX_EXTRACT) throw SevenZipException("Archive expands beyond 2 GB")
                    o.write(data)
                    data.size
                }
            }
            override fun setOperationResult(result: ExtractOperationResult) {
                stream?.close()
                stream = null
                if (result != ExtractOperationResult.OK) problem = "Extraction failed: the file is damaged or password-protected"
            }
        })
    } finally { stream?.close() }
    check(problem == null) { problem!! }
}

fun extract(source: File) {
    val out = target(source.parentFile!!, source.nameWithoutExtension.removeSuffix(".tar"))
    check(out.mkdir()) { "Couldn’t create the folder" }
    try {
        unpack(source, out)
        // .tar.gz, .tgz, .tar.xz and similar unpack to one .tar first.
        val inner = out.listFiles()?.singleOrNull()
        if (source.extension.lowercase() != "tar" && inner != null && inner.isFile && inner.extension.equals("tar", true)) {
            unpack(inner, out)
            inner.delete()
        }
    } catch (e: Exception) { out.deleteRecursively(); throw e }
}

/** Hands one file to another app with temporary read access. */
fun sendOut(context: Context, file: File, share: Boolean) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
    val intent = if (share) Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
        else Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
    intent.clipData = ClipData.newRawUri(file.name, uri)
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, if (share) "Share" else "Open with"))
}
