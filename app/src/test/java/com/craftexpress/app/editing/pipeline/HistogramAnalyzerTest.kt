package com.craftexpress.app.editing.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistogramAnalyzerTest {

    @Test
    fun clippingDetectionFlagsExtremeShadowsAndHighlightsAndIgnoresMidtones() {
        val analyzer = HistogramAnalyzer()
        val width = 8
        val height = 8
        val midtonePixels = IntArray(width * height) { 0xFF808080.toInt() }

        val midtoneHist = analyzer.analyzeArgbPixels(midtonePixels, width, height, stride = 1)
        assertFalse(midtoneHist.hasShadowClipping)
        assertFalse(midtoneHist.hasHighlightClipping)
        assertEquals(1f, midtoneHist.luma[128], 1e-4f)

        // Saturated pure green is bright in G=255 but R=0,B=0 -> not white highlight or black shadow clipping
        val greenPixels = IntArray(width * height) { 0xFF00FF00.toInt() }
        val greenHist = analyzer.analyzeArgbPixels(greenPixels, width, height, stride = 1)
        assertFalse(greenHist.hasShadowClipping)
        assertFalse(greenHist.hasHighlightClipping)

        // Inject shadow <= 2 and highlight >= 253 pixels
        val mixedPixels = midtonePixels.clone()
        mixedPixels[0] = 0xFF020201.toInt()
        mixedPixels[1] = 0xFFFDFEFE.toInt()
        val mixedHist = analyzer.analyzeArgbPixels(mixedPixels, width, height, stride = 1)
        assertTrue(mixedHist.hasShadowClipping)
        assertTrue(mixedHist.hasHighlightClipping)
    }

    @Test
    fun analyzerReusesInternalBinsAcrossRepeatedFramesWithoutLeakingCounts() {
        val analyzer = HistogramAnalyzer()
        val pixelsA = IntArray(64) { 0xFF000000.toInt() }
        val first = analyzer.analyzeArgbPixels(pixelsA, 8, 8, stride = 1, revision = 1L)
        assertTrue(first.hasShadowClipping)
        assertEquals(1f, first.red[0], 1e-4f)

        val pixelsB = IntArray(64) { 0xFF6496C8.toInt() }
        val second = analyzer.analyzeArgbPixels(pixelsB, 8, 8, stride = 1, revision = 2L)
        assertFalse(second.hasShadowClipping)
        assertFalse(second.hasHighlightClipping)
        assertEquals(0f, second.red[0], 1e-5f)
        assertEquals(1f, second.red[100], 1e-4f)
        assertEquals(1f, second.green[150], 1e-4f)
        assertEquals(1f, second.blue[200], 1e-4f)
        assertEquals(2, analyzer.analyzeCallCount)
    }

    @Test
    fun clippingOverlayMaskPaintsBlueShadowsRedHighlightsAndClearsNeutralPixels() {
        val src = intArrayOf(
            0xFF010202.toInt(),
            0xFF808080.toInt(),
            0xFFFEFEFD.toInt(),
        )
        val dst = IntArray(3)
        HistogramAnalyzer.fillClippingOverlayPixels(
            srcPixels = src,
            dstMaskPixels = dst,
            count = 3,
            showShadowClipping = true,
            showHighlightClipping = true,
        )
        assertEquals(HistogramAnalyzer.SHADOW_OVERLAY_ARGB, dst[0])
        assertEquals(0, dst[1])
        assertEquals(HistogramAnalyzer.HIGHLIGHT_OVERLAY_ARGB, dst[2])

        HistogramAnalyzer.fillClippingOverlayPixels(
            srcPixels = src,
            dstMaskPixels = dst,
            count = 3,
            showShadowClipping = false,
            showHighlightClipping = true,
        )
        assertEquals(0, dst[0])
        assertEquals(HistogramAnalyzer.HIGHLIGHT_OVERLAY_ARGB, dst[2])
    }
}
