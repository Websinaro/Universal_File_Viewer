package com.universalfileviewer

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.universalfileviewer.core.fileaccess.FileNotAvailableException
import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.data.fileaccess.ContentUriFileRepository
import com.universalfileviewer.domain.models.FileLocation
import com.universalfileviewer.domain.usecases.OpenFileUseCase
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs on a device/emulator. Uses file:// URIs, which ContentResolver also serves, so no
 * document provider UI is needed. Picking through the real SAF UI must be checked manually.
 */
@RunWith(AndroidJUnit4::class)
class ContentUriFileRepositoryTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = File(context.cacheDir, "ufv-test").apply { deleteRecursively(); mkdirs() }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun locationOf(file: File) = FileLocation(Uri.fromFile(file).toString())

    @Test
    fun packageNameIsCorrect() {
        assertEquals("com.universalfileviewer", context.packageName)
    }

    @Test
    fun describeAndRead_regularFile() = runBlocking {
        val bytes = ByteArray(1000) { it.toByte() }
        val file = File(dir, "sample.bin").apply { writeBytes(bytes) }
        val repo = ContentUriFileRepository(context)

        OpenFileUseCase(repo)(locationOf(file)).use { opened ->
            assertEquals("sample.bin", opened.metadata.displayName)
            assertEquals("bin", opened.metadata.extension)
            assertEquals(1000L, opened.metadata.sizeBytes)
            assertArrayEquals(bytes.copyOfRange(10, 20), opened.reader.readRange(10, 10))
            assertTrue(opened.reader.isRandomAccess)
        }
    }

    @Test
    fun open_doesNotModifyTheFile() = runBlocking {
        val bytes = ByteArray(256) { (it * 3).toByte() }
        val file = File(dir, "keep.dat").apply { writeBytes(bytes) }
        val modified = file.lastModified()

        val source = ContentUriFileRepository(context).open(locationOf(file))
        SafeByteReader(source).use { it.readFirstBytes(256); it.readLastBytes(16) }

        assertArrayEquals(bytes, file.readBytes())
        assertEquals(modified, file.lastModified())
    }

    @Test
    fun open_missingFile_throwsFileNotAvailable() {
        val missing = File(dir, "gone.bin")
        assertThrows(FileNotAvailableException::class.java) {
            runBlocking { ContentUriFileRepository(context).open(locationOf(missing)) }
        }
    }
}
