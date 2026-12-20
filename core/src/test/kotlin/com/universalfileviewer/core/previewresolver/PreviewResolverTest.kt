package com.universalfileviewer.core.previewresolver

import com.universalfileviewer.core.detection.ContentCategory
import com.universalfileviewer.core.detection.DetectionStatus
import com.universalfileviewer.core.detection.PreviewType
import com.universalfileviewer.core.signatures.FormatRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewResolverTest {

    private val full = PreviewResolver(PreviewType.values().toSet())
    private val fallbacks = PreviewResolver(PreviewResolver.FALLBACKS_ONLY)

    private fun resolve(r: PreviewResolver, id: String, status: DetectionStatus = DetectionStatus.KNOWN, confidence: Double = 0.97) =
        r.resolve(PreviewCandidate(FormatRegistry.require(id), status, confidence))

    @Test
    fun exampleRoutes() {
        assertEquals(PreviewType.IMAGE, resolve(full, "png").type)
        assertEquals(PreviewType.PDF, resolve(full, "pdf").type)
        assertEquals(PreviewType.JSON_TREE, resolve(full, "json").type)
        assertEquals(PreviewType.TEXT, resolve(full, "txt").type)
        assertEquals(PreviewType.MODEL_3D, resolve(full, "glb").type)
        assertEquals(PreviewType.VIDEO, resolve(full, "mp4").type)
        assertEquals(PreviewType.ARCHIVE, resolve(full, "zip").type)
        assertEquals(PreviewType.HEX, resolve(full, "binary", DetectionStatus.UNKNOWN, 0.5).type)
    }

    @Test
    fun everyRegisteredFormat_gets_itsPreferredViewer_whenAllEnginesExist() {
        for (f in FormatRegistry.all) {
            val d = full.resolve(PreviewCandidate(f, DetectionStatus.KNOWN, 0.97))
            if (f.category == ContentCategory.EMPTY) assertEquals(PreviewType.FALLBACK_TEXT, d.type)
            else assertEquals(f.id, f.preview, d.type)
        }
    }

    @Test
    fun everyRegisteredFormat_alwaysGetsAUsableViewer_evenWithoutEngines() {
        for (f in FormatRegistry.all) for (s in DetectionStatus.values()) {
            val d = fallbacks.resolve(PreviewCandidate(f, s, 0.9))
            assertTrue("${f.id}/$s -> ${d.type}", d.type in PreviewResolver.FALLBACKS_ONLY)
        }
    }

    @Test
    fun unknownText_andUnknownBinary_useTheFallbackViewers() {
        assertEquals(PreviewType.FALLBACK_TEXT, resolve(full, "unknown-text", DetectionStatus.UNKNOWN, 0.6).type)
        assertEquals(PreviewType.FALLBACK_HEX, resolve(full, "unknown-binary", DetectionStatus.UNKNOWN, 0.2).type)
    }

    @Test
    fun corruptedAndUnsupported_neverReachADedicatedParser() {
        assertEquals(PreviewType.FALLBACK_HEX, resolve(full, "png", DetectionStatus.CORRUPTED).type)
        assertEquals(PreviewType.FALLBACK_TEXT, resolve(full, "json", DetectionStatus.CORRUPTED).type)
        assertEquals(PreviewType.FALLBACK_HEX, resolve(full, "sqlite", DetectionStatus.UNSUPPORTED).type)
        assertEquals(PreviewType.HEX, resolve(full, "ole2", DetectionStatus.AMBIGUOUS, 0.6).type)
    }

    @Test
    fun lowConfidence_fallsBackToGenericInspection() {
        assertEquals(PreviewType.FALLBACK_HEX, resolve(full, "png", DetectionStatus.PROBABLE, 0.3).type)
    }

    @Test
    fun missingEngines_degradeStepByStep() {
        val textOnly = PreviewResolver(PreviewResolver.FALLBACKS_ONLY + PreviewType.TEXT)
        val d = resolve(textOnly, "json")
        assertEquals(PreviewType.TEXT, d.type)
        assertEquals(PreviewType.JSON_TREE, d.intended)
        assertEquals(PreviewType.FALLBACK_HEX, resolve(textOnly, "png").type)
    }

    @Test
    fun fallbackViewersAreMandatory() {
        assertThrows(IllegalArgumentException::class.java) { PreviewResolver(setOf(PreviewType.TEXT)) }
    }

    @Test
    fun rulesAreAStrategyList_notAHardcodedChain() {
        val custom = PreviewResolver(
            PreviewType.values().toSet(),
            listOf(
                PreviewRule { c -> if (c.format.id == "png") PreviewType.HEX else null },
                PreviewRule { c -> c.format.preview },
            ),
        )
        assertEquals(PreviewType.HEX, resolve(custom, "png").type)
        assertEquals(PreviewType.PDF, resolve(custom, "pdf").type)
    }
}
