package com.universalfileviewer.domain

import com.universalfileviewer.core.fileaccess.ByteSource
import com.universalfileviewer.core.fileaccess.InMemoryByteSource
import com.universalfileviewer.core.fileaccess.NotAFileException
import com.universalfileviewer.core.fileaccess.UNKNOWN_SIZE
import com.universalfileviewer.core.metadata.FileMetadata
import com.universalfileviewer.core.metadata.FileMetadataExtractor
import com.universalfileviewer.core.metadata.RawFileInfo
import com.universalfileviewer.domain.models.FileLocation
import com.universalfileviewer.domain.repositories.FileRepository
import com.universalfileviewer.domain.usecases.OpenFileUseCase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenFileUseCaseTest {

    private class FakeRepository(
        private val raw: RawFileInfo,
        private val content: ByteArray,
    ) : FileRepository {
        var openCalls = 0
        override suspend fun describe(location: FileLocation): FileMetadata = FileMetadataExtractor.extract(raw)
        override suspend fun open(location: FileLocation, declaredSize: Long): ByteSource {
            openCalls++
            return InMemoryByteSource(content)
        }
    }

    private val loc = FileLocation("content://fake/1")

    @Test
    fun opensFile_andExposesBoundedReader() = runBlocking {
        val repo = FakeRepository(RawFileInfo("u", "a.bin", sizeBytes = 4), byteArrayOf(1, 2, 3, 4))
        OpenFileUseCase(repo)(loc).use { f ->
            assertEquals("a.bin", f.metadata.displayName)
            assertArrayEquals(byteArrayOf(1, 2), f.reader.readFirstBytes(2))
            assertTrue(f.metadata.warnings.isEmpty())
        }
    }

    @Test
    fun unknownProviderSize_isReplacedByActualSize() = runBlocking {
        val repo = FakeRepository(RawFileInfo("u", "a.bin", sizeBytes = UNKNOWN_SIZE), ByteArray(7))
        OpenFileUseCase(repo)(loc).use { f ->
            assertEquals(7L, f.metadata.sizeBytes)
            assertTrue(f.metadata.warnings.isEmpty())
        }
    }

    @Test
    fun sizeMismatch_actualSizeWins_andIsReportedAsWarning() = runBlocking {
        val repo = FakeRepository(RawFileInfo("u", "a.bin", sizeBytes = 999), ByteArray(7))
        OpenFileUseCase(repo)(loc).use { f ->
            assertEquals(7L, f.metadata.sizeBytes)
            assertEquals(1, f.metadata.warnings.size)
        }
    }

    @Test
    fun directory_isRejected_andNeverOpened() {
        val repo = FakeRepository(RawFileInfo("u", "folder", isDirectory = true), ByteArray(0))
        assertThrows(NotAFileException::class.java) { runBlocking { OpenFileUseCase(repo)(loc) } }
        assertEquals(0, repo.openCalls)
    }

    @Test
    fun blankLocation_isRejected() {
        assertThrows(IllegalArgumentException::class.java) { FileLocation("  ") }
    }
}
