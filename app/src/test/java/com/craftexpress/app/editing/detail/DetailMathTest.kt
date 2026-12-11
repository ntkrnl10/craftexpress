package com.craftexpress.app.editing.detail

import com.craftexpress.app.editing.color.WorkingColorSpace
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DetailMathTest {

    @Test
    fun identityBypassReportsZeroHaloAndSkipsProcessing() {
        val identity = DetailAdjustments.Default
        assertTrue(identity.isIdentity)
        assertEquals(0, DetailMath.computeTotalHaloRows(identity, 2.0f))

        val src = FloatArray(16 * 16 * 3) { (it % 7) * 0.1f }
        val dst = FloatArray(src.size) { -1f }
        DetailMath.applyNoiseReductionRows(src, dst, 16, 16, 0, 16, identity, WorkingColorSpace.SRGB, 1f)
        DetailMath.applySharpeningRows(src, dst, 16, 16, 0, 16, identity, WorkingColorSpace.SRGB, 1f)
        assertTrue(dst.all { it == -1f })
    }

    @Test
    fun sharpeningBoostsStepEdgeWhileMaskingProtectsFlatRegion() {
        val w = 24
        val h = 16
        val src = FloatArray(w * h * 3)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val base = (y * w + x) * 3
                val v = when {
                    x < 8 -> 0.50f + ((x + y) % 2) * 0.01f // subtle flat sky texture
                    x < 16 -> 0.25f // dark half before strong step
                    else -> 0.75f // bright half after strong step
                }
                src[base] = v
                src[base + 1] = v
                src[base + 2] = v
            }
        }

        val unmasked = DetailAdjustments(sharpening = 85f, sharpeningRadius = 1.0f, sharpeningMasking = 0f)
        val masked = DetailAdjustments(sharpening = 85f, sharpeningRadius = 1.0f, sharpeningMasking = 75f)

        val outUnmasked = FloatArray(src.size)
        val outMasked = FloatArray(src.size)
        DetailMath.applySharpeningRows(src, outUnmasked, w, h, 0, h, unmasked, WorkingColorSpace.SRGB, 1f)
        DetailMath.applySharpeningRows(src, outMasked, w, h, 0, h, masked, WorkingColorSpace.SRGB, 1f)

        // Contrast across step edge (x=15 vs x=16) increases cleanly on row y=8
        val unmaskedStep = outUnmasked[(8 * w + 16) * 3] - outUnmasked[(8 * w + 15) * 3]
        val maskedStep = outMasked[(8 * w + 16) * 3] - outMasked[(8 * w + 15) * 3]
        assertTrue(unmaskedStep > 0.50f)
        assertTrue(maskedStep > 0.50f)

        // Masked sharpening perturbs flat subtle texture (x=3..5) far less than unmasked
        var flatDiffUnmasked = 0f
        var flatDiffMasked = 0f
        for (x in 2..5) {
            val idx = (8 * w + x) * 3
            flatDiffUnmasked += abs(outUnmasked[idx] - src[idx])
            flatDiffMasked += abs(outMasked[idx] - src[idx])
        }
        assertTrue(flatDiffMasked < flatDiffUnmasked * 0.25f)
    }

    @Test
    fun luminanceNrReducesNoiseVarianceWhilePreservingStepEdge() {
        val w = 24
        val h = 16
        val src = FloatArray(w * h * 3)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 3
                val hash = ((x * 73 + y * 151 + x * y * 19) and 0xFF) / 255f
                val noise = (hash - 0.5f) * 0.06f
                val v = (if (x < 12) 0.25f + noise else 0.85f).coerceIn(0f, 1f)
                src[idx] = v
                src[idx + 1] = v
                src[idx + 2] = v
            }
        }

        val nr = DetailAdjustments(luminanceNoiseReduction = 85f)
        val dst = FloatArray(src.size)
        DetailMath.applyNoiseReductionRows(src, dst, w, h, 0, h, nr, WorkingColorSpace.SRGB, 1f)

        // Check luminance noise MSE drops substantially in flat noisy patch (x in 3..8, y in 3..12)
        var sseIn = 0f
        var sseOut = 0f
        for (y in 3..12) {
            for (x in 3..8) {
                val idx = (y * w + x) * 3
                val dIn = src[idx] - 0.25f
                val dOut = dst[idx] - 0.25f
                sseIn += dIn * dIn
                sseOut += dOut * dOut
            }
        }
        assertTrue(sseOut < sseIn * 0.4f)

        // Strong edge jump (x=11 -> x=12) remains sharp
        val edgeJump = dst[(8 * w + 12) * 3] - dst[(8 * w + 11) * 3]
        assertTrue(edgeJump > 0.45f)
    }

    @Test
    fun colorNrReducesChromaSpeckleWithoutChangingPixelLuminance() {
        val w = 16
        val h = 16
        val src = FloatArray(w * h * 3)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 3
                // Equal luminance L ~= 0.5 with pseudo-random red/green/blue chroma speckles
                when ((x * 37 + y * 59 + x * y) % 3) {
                    0 -> {
                        src[idx] = 0.65f
                        src[idx + 1] = 0.44f
                        src[idx + 2] = 0.50f
                    }
                    1 -> {
                        src[idx] = 0.35f
                        src[idx + 1] = 0.53f
                        src[idx + 2] = 0.50f
                    }
                    else -> {
                        src[idx] = 0.50f
                        src[idx + 1] = 0.50f
                        src[idx + 2] = 0.50f
                    }
                }
            }
        }

        val colorNrOnly = DetailAdjustments(colorNoiseReduction = 90f, luminanceNoiseReduction = 0f)
        val dst = FloatArray(src.size)
        DetailMath.applyNoiseReductionRows(src, dst, w, h, 0, h, colorNrOnly, WorkingColorSpace.SRGB, 1f)

        val lumaR = WorkingColorSpace.SRGB.lumaR
        val lumaG = WorkingColorSpace.SRGB.lumaG
        val lumaB = WorkingColorSpace.SRGB.lumaB
        var spreadSumIn = 0f
        var spreadSumOut = 0f
        for (y in 3..12) {
            for (x in 3..12) {
                val idx = (y * w + x) * 3
                val yIn = lumaR * src[idx] + lumaG * src[idx + 1] + lumaB * src[idx + 2]
                val yOut = lumaR * dst[idx] + lumaG * dst[idx + 1] + lumaB * dst[idx + 2]
                assertEquals(yIn, yOut, 1e-4f)
                spreadSumIn += abs(src[idx] - src[idx + 1])
                spreadSumOut += abs(dst[idx] - dst[idx + 1])
            }
        }
        assertTrue(spreadSumOut < spreadSumIn * 0.4f)
    }

    @Test
    fun resolutionScaleAndHaloRowsScaleCleanlyBetweenPreviewAndExport() {
        assertEquals(1.0f, DetailMath.computeResolutionScale(1600, 1200), 1e-5f)
        assertEquals(2.5f, DetailMath.computeResolutionScale(4000, 3000), 1e-5f)
        assertEquals(3.0f, DetailMath.computeResolutionScale(8000, 6000), 1e-5f)

        val active = DetailAdjustments(sharpening = 40f, sharpeningRadius = 2.0f, luminanceNoiseReduction = 30f)
        // NR halo (ceil(2 * 2.5) = 5) + Sharpen halo (ceil(2.0 * 2.5) = 5) = 10
        assertEquals(10, DetailMath.computeTotalHaloRows(active, 2.5f))
    }

    @Test
    fun chunkedRowProcessingMatchesFullPassBitForBit() {
        val w = 32
        val h = 24
        val src = FloatArray(w * h * 3) { i -> ((i * 19) % 255) / 255f }
        val detail = DetailAdjustments(
            sharpening = 55f,
            sharpeningRadius = 1.6f,
            sharpeningMasking = 30f,
            luminanceNoiseReduction = 40f,
            colorNoiseReduction = 50f,
        )

        val fullNr = FloatArray(src.size)
        val fullSharp = FloatArray(src.size)
        DetailMath.applyNoiseReductionRows(src, fullNr, w, h, 0, h, detail, WorkingColorSpace.DISPLAY_P3, 1.5f)
        DetailMath.applySharpeningRows(fullNr, fullSharp, w, h, 0, h, detail, WorkingColorSpace.DISPLAY_P3, 1.5f)

        val splitNr = FloatArray(src.size)
        val splitSharp = FloatArray(src.size)
        DetailMath.applyNoiseReductionRows(src, splitNr, w, h, 0, 11, detail, WorkingColorSpace.DISPLAY_P3, 1.5f)
        DetailMath.applyNoiseReductionRows(src, splitNr, w, h, 11, h, detail, WorkingColorSpace.DISPLAY_P3, 1.5f)
        DetailMath.applySharpeningRows(splitNr, splitSharp, w, h, 0, 11, detail, WorkingColorSpace.DISPLAY_P3, 1.5f)
        DetailMath.applySharpeningRows(splitNr, splitSharp, w, h, 11, h, detail, WorkingColorSpace.DISPLAY_P3, 1.5f)

        assertArrayEquals(fullSharp, splitSharp, 0f)
    }
}
