package com.craftexpress.app.editing.pipeline

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.export.StripPixelEditProcessor
import com.craftexpress.app.editing.model.EditAdjustments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OutputQuantizerTest {

    @Test
    fun tpdfOffsetsAreStrictlyBoundedAndZeroMean() {
        var sum = 0.0
        val count = 10_000
        for (i in 0 until count) {
            val offset = OutputQuantizer.tpdfOffset(i)
            assertTrue("Offset $offset exceeded (-0.5, 0.5)", offset > -0.5f && offset < 0.5f)
            sum += offset
        }
        val mean = sum / count.toDouble()
        assertTrue("TPDF mean bias too large: $mean", abs(mean) < 0.02)
    }

    @Test
    fun exactIntegersAndNeutralColorsNeverIntroduceChromaOrBias() {
        for (channel in 0..255) {
            val unit = channel / 255f
            for (pixelIdx in 0 until 256) {
                val offset = OutputQuantizer.tpdfOffset(pixelIdx)
                assertEquals(channel, OutputQuantizer.quantizeChannel(unit, offset))
            }
        }

        // Neutral gray gradient stays strictly R==G==B under achromatic TPDF dithering
        val width = 256
        val height = 32
        val source = IntArray(width * height) { i ->
            val v = i % width
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val dest = IntArray(source.size)
        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = dest,
            adjustments = EditAdjustments(exposure = 0.65f, shadows = 50f),
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )
        for (pixel in dest) {
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            assertEquals(r, g)
            assertEquals(g, b)
        }
    }

    @Test
    fun tpdfReducesLowPassContourErrorOnLiftedShadowGradientWithinOneLsbBound() {
        val width = 256
        val height = 64
        val source = IntArray(width * height) { idx ->
            val x = idx % width
            val level = 4 + (x * 28) / width // shallow dark ramp where lifting causes banding
            (0xFF shl 24) or (level shl 16) or (level shl 8) or level
        }
        val adjustments = EditAdjustments(exposure = 1.75f, shadows = 75f)
        val compiled = AdjustmentMath.compile(adjustments, WorkingColorSpace.SRGB)

        val nearestOut = IntArray(source.size)
        val tpdfOut = IntArray(source.size)
        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = nearestOut,
            adjustments = adjustments,
            quantizationMode = OutputQuantizer.QuantizationMode.NEAREST,
        )
        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = tpdfOut,
            adjustments = adjustments,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )

        val floatRef = FloatArray(width)
        val rgbTmp = FloatArray(3)
        for (x in 0 until width) {
            val level = ((source[x] ushr 16) and 0xFF) / 255f
            AdjustmentMath.processRgb(level, level, level, compiled, rgbTmp)
            floatRef[x] = rgbTmp[0].coerceIn(0f, 1f) * 255f
        }

        // Check per-pixel error stays <= 1 LSB from nearest rounding and zero mean shift
        var tpdfBiasSum = 0.0
        for (i in source.indices) {
            val x = i % width
            val nr = (nearestOut[i] ushr 16) and 0xFF
            val tr = (tpdfOut[i] ushr 16) and 0xFF
            assertTrue("Single-pixel difference > 1 LSB", abs(nr - tr) <= 1)
            tpdfBiasSum += (tr - floatRef[x])
        }
        val tpdfMeanBias = tpdfBiasSum / source.size
        assertTrue("Mean bias too high: $tpdfMeanBias", abs(tpdfMeanBias) < 0.05)

        // Compare column-averaged tonal fidelity (equivalent to visual smoothing over a vertical strip)
        var nearestColErr = 0.0
        var tpdfColErr = 0.0
        for (x in 0 until width) {
            var nearestSum = 0.0
            var tpdfSum = 0.0
            for (y in 0 until height) {
                val idx = y * width + x
                nearestSum += ((nearestOut[idx] ushr 16) and 0xFF)
                tpdfSum += ((tpdfOut[idx] ushr 16) and 0xFF)
            }
            nearestColErr += abs(nearestSum / height - floatRef[x])
            tpdfColErr += abs(tpdfSum / height - floatRef[x])
        }
        val avgNearestColErr = nearestColErr / width
        val avgTpdfColErr = tpdfColErr / width
        assertTrue(
            "Expected TPDF column MAE ($avgTpdfColErr) < Nearest column MAE ($avgNearestColErr)",
            avgTpdfColErr < avgNearestColErr,
        )
    }

    @Test
    fun tpdfDitheredStripProcessingMatchesFullBufferAcrossArbitraryStripHeights() = runTest {
        val width = 61
        val height = 43
        val source = IntArray(width * height) { i ->
            val r = (i * 19 + 11) and 0xFF
            val g = (i * 37 + 53) and 0xFF
            val b = (i * 13 + 71) and 0xFF
            (0xCC shl 24) or (r shl 16) or (g shl 8) or b
        }
        val adjustments = EditAdjustments(exposure = 0.9f, contrast = 18f, highlights = -25f)

        val fullBuffer = IntArray(source.size)
        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = fullBuffer,
            adjustments = adjustments,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )

        val stripBuffer = IntArray(source.size)
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            adjustments = adjustments,
            stripHeight = 9,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
            readStrip = { y, rows, buf ->
                System.arraycopy(source, y * width, buf, 0, rows * width)
            },
            writeStrip = { y, rows, buf ->
                System.arraycopy(buf, 0, stripBuffer, y * width, rows * width)
            },
            dispatcher = Dispatchers.Unconfined,
        )

        assertArrayEquals(fullBuffer, stripBuffer)
    }
}
