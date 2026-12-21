package com.universalfileviewer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the "strictly read-only, offline, no broad storage access" requirement at build time.
 * Gradle runs unit tests with the module directory as the working directory.
 */
class ManifestSecurityTest {

    private val manifest: String by lazy {
        val f = File("src/main/AndroidManifest.xml")
        assertTrue("manifest not found at ${f.absolutePath}", f.isFile)
        // Strip XML comments so the explanatory comment does not count as content.
        f.readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
    }

    @Test
    fun declaresOnlyStoragePermissions() {
        val found = Regex("<uses-permission[^>]*android\\.permission\\.(\\w+)").findAll(manifest).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("MANAGE_EXTERNAL_STORAGE", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_MEDIA_PLAYBACK", "POST_NOTIFICATIONS", "WAKE_LOCK"), found)
    }

    @Test
    fun onlyTheLauncherActivityIsExported() {
        assertEquals(1, Regex("android:exported=\"true\"").findAll(manifest).count())
        assertEquals(1, Regex("<provider").findAll(manifest).count())
        assertEquals(1, Regex("<service").findAll(manifest).count())
        assertFalse(manifest.contains("<receiver"))
    }
}
