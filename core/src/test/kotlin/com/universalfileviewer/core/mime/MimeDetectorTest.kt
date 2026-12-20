package com.universalfileviewer.core.mime

import com.universalfileviewer.core.signatures.FormatRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MimeDetectorTest {
    @Test fun normalisesParametersAndCase() = assertEquals("text/plain", MimeDetector.normalise("Text/Plain; charset=utf-8"))
    @Test fun rejectsGarbage() = assertNull(MimeDetector.normalise("garbage"))
    @Test fun genericTypesCarryNoInformation() {
        assertTrue(MimeDetector.isGeneric(null))
        assertTrue(MimeDetector.isGeneric("application/octet-stream"))
        assertNull(MimeDetector.formatFor("application/octet-stream"))
    }
    @Test fun mapsCanonicalAndAliasTypes() {
        assertEquals("png", MimeDetector.formatFor("image/png")?.id)
        assertEquals("jpeg", MimeDetector.formatFor("image/jpg")?.id)
        assertEquals("zip", MimeDetector.formatFor("application/x-zip-compressed")?.id)
        assertEquals("txt", MimeDetector.formatFor("text/plain")?.id)
    }
    @Test fun compatibility() {
        val png = FormatRegistry.require("png")
        assertTrue(MimeDetector.isCompatible("image/png", png))
        assertTrue(MimeDetector.isCompatible(null, png))
        assertTrue(MimeDetector.isCompatible("application/octet-stream", png))
        assertFalse(MimeDetector.isCompatible("image/jpeg", png))
        assertTrue(MimeDetector.isCompatible("text/x-whatever", FormatRegistry.require("py")))
        assertTrue(MimeDetector.isCompatible("text/plain", FormatRegistry.require("json")))
    }
}
