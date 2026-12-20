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
    fun declaresNoPermissionsAtAll() {
        assertFalse("<uses-permission> found", manifest.contains("<uses-permission"))
    }

    @Test
    fun hasNoStorageInstallOrNetworkPermissions() {
        val forbidden = listOf(
            "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE",
            "READ_MEDIA", "REQUEST_INSTALL_PACKAGES", "INTERNET", "ACCESS_NETWORK_STATE",
        )
        for (p in forbidden) assertFalse("forbidden permission $p", manifest.contains(p))
    }

    @Test
    fun legacyExternalStorageIsNotRequested() {
        assertFalse(manifest.contains("requestLegacyExternalStorage"))
    }

    @Test
    fun onlyTheLauncherActivityIsExported() {
        assertEquals(1, Regex("android:exported=\"true\"").findAll(manifest).count())
        assertFalse(manifest.contains("<provider"))
        assertFalse(manifest.contains("<service"))
        assertFalse(manifest.contains("<receiver"))
    }
}
