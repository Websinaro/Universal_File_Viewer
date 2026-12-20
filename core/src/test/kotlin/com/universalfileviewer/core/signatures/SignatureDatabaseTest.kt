package com.universalfileviewer.core.signatures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignatureDatabaseTest {

    @Test
    fun everyRuleReferencesARegisteredFormat() {
        for (r in SignatureDatabase.rules) assertNotNull("unknown format '${r.formatId}'", FormatRegistry.byId(r.formatId))
    }

    @Test
    fun registryIdsAreUnique_andExtensionsLowerCaseWithoutDots() {
        val ids = FormatRegistry.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (f in FormatRegistry.all) for (e in f.extensions) {
            assertEquals(e.lowercase(), e)
            assertTrue("dot in '$e'", !e.contains('.'))
        }
    }

    @Test
    fun patternsAndMasksAreConsistent() {
        for (r in SignatureDatabase.rules) for (p in r.parts) {
            assertTrue(p.bytes.isNotEmpty())
            if (p.mask != null) assertEquals(p.bytes.size, p.mask.size)
        }
    }

    @Test
    fun requiredBytesFitInTheDefaultHead() {
        assertTrue(SignatureDatabase.maxRequiredBytes <= 64 * 1024)
    }

    @Test
    fun everySpecifiedFormatHasARegisteredEntry() {
        val required = listOf(
            "png", "jpeg", "gif", "webp", "bmp", "tiff", "ico", "svg", "heic", "heif", "avif", "pdf", "docx", "xlsx", "pptx",
            "odt", "ods", "odp", "rtf", "doc", "xls", "ppt", "mp3", "wav", "flac", "ogg", "m4a", "aac", "opus", "aiff", "midi",
            "mp4", "mkv", "avi", "mov", "webm", "3gp", "mpeg", "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "pe", "elf", "apk",
            "dex", "class", "wasm", "jar", "glb", "gltf", "fbx", "obj", "stl", "ply", "3ds", "dae", "json", "xml", "yaml", "csv",
            "tsv", "sql", "dockerfile", "makefile", "binary",
        )
        for (id in required) assertNotNull("missing format $id", FormatRegistry.byId(id))
    }

    @Test
    fun extensionLookupIsCaseInsensitive_andFileNamesWork() {
        assertEquals("kotlin", FormatRegistry.forExtension("KT").single().id)
        assertEquals("dockerfile", FormatRegistry.forFileName("Dockerfile")?.id)
    }
}
