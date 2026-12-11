package com.craftexpress.app.editing.depth

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.export.StripPixelEditProcessor
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.pipeline.CpuPixelEditProcessor
import com.craftexpress.app.editing.pipeline.OutputQuantizer
import com.craftexpress.app.editing.pipeline.PreviewBufferPool
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.vision.VisionLookProfile
import com.craftexpress.app.editing.vision.VisionToneMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OpticalDepthBlurProcessorTest {

    @Test
    fun defaultLensBlurAndZeroBlurAreBitExactNoOp() {
        val width = 24
        val height = 24
        val source = IntArray(width * height) { i ->
            val r = (i * 17) and 0xFF
            val g = (i * 31) and 0xFF
            val b = (i * 47) and 0xFF
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val depthMap = DepthMapBuffer(
            width = 12,
            height = 12,
            depth = FloatArray(144) { idx -> if (idx % 2 == 0) 0.9f else 0.1f },
        )

        val destDefault = IntArray(source.size)
        OpticalDepthBlurProcessor.applyToArgbPixels(
            source = source,
            destination = destDefault,
            width = width,
            height = height,
            lensBlur = LensBlurAdjustments.Default,
            depthMap = depthMap,
        )
        assertArrayEquals(source, destDefault)

        val destZero = IntArray(source.size)
        OpticalDepthBlurProcessor.applyToArgbPixels(
            source = source,
            destination = destZero,
            width = width,
            height = height,
            lensBlur = LensBlurAdjustments(blurAmount = 0f, bokehBoost = 80f, focalDepth = 0.2f),
            depthMap = depthMap,
        )
        assertArrayEquals(source, destZero)

        val destNullDepth = IntArray(source.size)
        OpticalDepthBlurProcessor.applyToArgbPixels(
            source = source,
            destination = destNullDepth,
            width = width,
            height = height,
            lensBlur = LensBlurAdjustments(blurAmount = 75f),
            depthMap = null,
        )
        assertArrayEquals(source, destNullDepth)
    }

    @Test
    fun twoPlaneFocalFlipReversesBlurBetweenForegroundAndBackground() {
        val width = 64
        val height = 40
        // High-frequency vertical stripes in both halves: sharp pixels keep high local contrast
        val source = IntArray(width * height) { idx ->
            val x = idx % width
            val v = if (x % 2 == 0) 230 else 30
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val depth = FloatArray(width * height) { idx ->
            val x = idx % width
            if (x < width / 2) 0.9f else 0.1f
        }
        val depthMap = DepthMapBuffer(width, height, depth)

        // Focus on foreground (0.9f): left stays sharp, right becomes blurred
        val fgFocused = IntArray(source.size)
        OpticalDepthBlurProcessor.applyToArgbPixels(
            source = source,
            destination = fgFocused,
            width = width,
            height = height,
            lensBlur = LensBlurAdjustments(blurAmount = 80f, focalDepth = 0.9f, focusRange = 15f),
            depthMap = depthMap,
        )
        val fgLeftContrast = measureHorizontalContrast(fgFocused, width, height, 4 until (width / 2 - 4))
        val fgRightContrast = measureHorizontalContrast(fgFocused, width, height, (width / 2 + 4) until (width - 4))
        assertTrue(
            "Expected in-focus foreground contrast ($fgLeftContrast) >> out-of-focus background ($fgRightContrast)",
            fgLeftContrast > fgRightContrast * 3.0,
        )

        // Flip focus to background (0.1f): right stays sharp, left becomes blurred
        val bgFocused = IntArray(source.size)
        OpticalDepthBlurProcessor.applyToArgbPixels(
            source = source,
            destination = bgFocused,
            width = width,
            height = height,
            lensBlur = LensBlurAdjustments(blurAmount = 80f, focalDepth = 0.1f, focusRange = 15f),
            depthMap = depthMap,
        )
        val bgLeftContrast = measureHorizontalContrast(bgFocused, width, height, 4 until (width / 2 - 4))
        val bgRightContrast = measureHorizontalContrast(bgFocused, width, height, (width / 2 + 4) until (width - 4))
        assertTrue(
            "Expected in-focus background contrast ($bgRightContrast) >> out-of-focus foreground ($bgLeftContrast)",
            bgRightContrast > bgLeftContrast * 3.0,
        )
    }

    @Test
    fun foregroundEdgeOcclusionPreventsBackgroundColorBleedIntoSharpForeground() {
        val width = 48
        val height = 32
        // Left half: in-focus dark foreground (RGB 20,20,20) at depth 0.92f
        // Right half: out-of-focus bright red background (RGB 250,20,20) at depth 0.10f
        val source = IntArray(width * height) { idx ->
            val x = idx % width
            if (x < width / 2) {
                (0xFF shl 24) or (20 shl 16) or (20 shl 8) or 20
            } else {
                (0xFF shl 24) or (250 shl 16) or (20 shl 8) or 20
            }
        }
        val depthMap = DepthMapBuffer(
            width = width,
            height = height,
            depth = FloatArray(width * height) { idx ->
                if (idx % width < width / 2) 0.92f else 0.10f
            },
        )
        val out = IntArray(source.size)
        OpticalDepthBlurProcessor.applyToArgbPixels(
            source = source,
            destination = out,
            width = width,
            height = height,
            lensBlur = LensBlurAdjustments(blurAmount = 90f, focalDepth = 0.92f, focusRange = 10f),
            depthMap = depthMap,
        )

        // Foreground edge pixel immediately left of boundary (x = width/2 - 1, y = height/2)
        // must remain near RGB(20, 20, 20) without bright red background bleeding across the edge.
        val edgePixel = out[(height / 2) * width + (width / 2 - 1)]
        val edgeRed = (edgePixel ushr 16) and 0xFF
        assertTrue("Expected zero/minimal background bleed onto foreground edge pixel, got R=$edgeRed", edgeRed <= 25)
    }

    @Test
    fun bokehBoostAmplifiesOutOfFocusSpecularSpotWithoutAffectingInFocusSpot() {
        val width = 48
        val height = 32
        val source = IntArray(width * height) {
            (0xFF shl 24) or (20 shl 16) or (20 shl 8) or 20
        }
        // Bright specular spot on left (out-of-focus background) and right (in-focus foreground)
        val leftSpotX = 12
        val rightSpotX = 36
        val spotY = 16
        source[spotY * width + leftSpotX] = (0xFF shl 24) or (255 shl 16) or (255 shl 8) or 255
        source[spotY * width + rightSpotX] = (0xFF shl 24) or (255 shl 16) or (255 shl 8) or 255

        val depthMap = DepthMapBuffer(
            width = width,
            height = height,
            depth = FloatArray(width * height) { idx ->
                if (idx % width < width / 2) 0.10f else 0.90f
            },
        )

        val noBoost = IntArray(source.size)
        OpticalDepthBlurProcessor.applyToArgbPixels(
            source = source,
            destination = noBoost,
            width = width,
            height = height,
            lensBlur = LensBlurAdjustments(blurAmount = 70f, focalDepth = 0.90f, bokehBoost = 0f),
            depthMap = depthMap,
        )

        val highBoost = IntArray(source.size)
        OpticalDepthBlurProcessor.applyToArgbPixels(
            source = source,
            destination = highBoost,
            width = width,
            height = height,
            lensBlur = LensBlurAdjustments(blurAmount = 70f, focalDepth = 0.90f, bokehBoost = 95f),
            depthMap = depthMap,
        )

        // In-focus spot at (rightSpotX, spotY) stays crisp white and identical
        assertEquals(noBoost[spotY * width + rightSpotX], highBoost[spotY * width + rightSpotX])

        // Out-of-focus disk around (leftSpotX, spotY) receives stronger linear-light specular energy
        val diskEnergyNoBoost = sumRegionLuma(noBoost, width, leftSpotX - 5..leftSpotX + 5, spotY - 5..spotY + 5)
        val diskEnergyHighBoost = sumRegionLuma(highBoost, width, leftSpotX - 5..leftSpotX + 5, spotY - 5..spotY + 5)
        assertTrue(
            "Expected high bokehBoost energy ($diskEnergyHighBoost) > zero boost ($diskEnergyNoBoost)",
            diskEnergyHighBoost > diskEnergyNoBoost * 1.15,
        )
    }

    @Test
    fun allApertureShapesProcessCleanly() {
        val width = 32
        val height = 32
        val source = IntArray(width * height) { i ->
            val v = if ((i / width + i % width) % 2 == 0) 220 else 40
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val depthMap = DepthMapBuffer(
            width = 16,
            height = 16,
            depth = FloatArray(256) { idx -> (idx % 16) / 15f },
        )

        for (shape in BokehApertureShape.entries) {
            val out = IntArray(source.size)
            OpticalDepthBlurProcessor.applyToArgbPixels(
                source = source,
                destination = out,
                width = width,
                height = height,
                lensBlur = LensBlurAdjustments(
                    blurAmount = 65f,
                    focalDepth = 0.8f,
                    bokehBoost = 50f,
                    apertureShape = shape,
                ),
                depthMap = depthMap,
            )
            val nonBlack = out.count { (it and 0x00FFFFFF) > 0 }
            assertEquals("All pixels valid for aperture=$shape", source.size, nonBlack)
        }
    }

    @Test
    fun fullBufferMatchesStripProcessorWithLensBlurVisionDetailAndEffects() = runTest {
        val width = 45
        val height = 35
        val source = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val a = (200 + (index * 7) % 56) and 0xFF
            val base = if (x < width / 2) 55 else 195
            val r = (base + ((x * 13 + y * 5) % 45) - 22).coerceIn(0, 255)
            val g = (base + ((x * 7 + y * 11) % 35) - 17).coerceIn(0, 255)
            val b = (base + ((x * 3 + y * 17) % 39) - 19).coerceIn(0, 255)
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        val depthMap = DepthMapBuffer(
            width = 24,
            height = 18,
            depth = FloatArray(24 * 18) { i ->
                val x = i % 24
                val y = i / 24
                ((x / 23f) * 0.6f + (y / 17f) * 0.4f).coerceIn(0f, 1f)
            },
        )

        val adjustments = EditAdjustments(
            exposure = 0.2f,
            detail = DetailAdjustments(
                sharpening = 55f,
                luminanceNoiseReduction = 35f,
            ),
            effects = EffectsAdjustments(
                clarity = 25f,
                dehaze = 20f,
                grainAmount = 30f,
            ),
            vision = HarmonixVisionAdjustments(
                toneMapper = VisionToneMapper.AGX_NEUTRAL,
                lookProfile = VisionLookProfile.CINE_WARM,
                lookStrength = 70f,
                halationIntensity = 35f,
                halationRadius = 25f,
            ),
            lensBlur = LensBlurAdjustments(
                blurAmount = 60f,
                focalDepth = 0.72f,
                focusRange = 22f,
                bokehBoost = 40f,
                apertureShape = BokehApertureShape.OCTAGONAL,
            ),
        )

        val expected = IntArray(source.size)
        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = expected,
            width = width,
            height = height,
            adjustments = adjustments,
            depthMap = depthMap,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )

        val inPlace = source.copyOf()
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            stripHeight = 5,
            adjustments = adjustments,
            depthMap = depthMap,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
            readStrip = { y, rows, buffer ->
                System.arraycopy(inPlace, y * width, buffer, 0, rows * width)
            },
            writeStrip = { y, rows, buffer ->
                System.arraycopy(buffer, 0, inPlace, y * width, rows * width)
            },
            dispatcher = Dispatchers.Unconfined,
        )

        assertArrayEquals(expected, inPlace)
    }

    private fun measureHorizontalContrast(
        pixels: IntArray,
        width: Int,
        height: Int,
        xRange: IntRange,
    ): Double {
        var totalDiff = 0.0
        var count = 0
        for (y in 4 until (height - 4)) {
            val rowOffset = y * width
            for (x in xRange) {
                val c0 = (pixels[rowOffset + x] ushr 8) and 0xFF
                val c1 = (pixels[rowOffset + x + 1] ushr 8) and 0xFF
                totalDiff += abs(c0 - c1)
                count++
            }
        }
        return if (count > 0) totalDiff / count else 0.0
    }

    private fun sumRegionLuma(
        pixels: IntArray,
        width: Int,
        xRange: IntRange,
        yRange: IntRange,
    ): Long {
        var sum = 0L
        for (y in yRange) {
            val rowOffset = y * width
            for (x in xRange) {
                val p = pixels[rowOffset + x]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                sum += (r + g + b)
            }
        }
        return sum
    }

    @Test
    fun halfResBokehPreservesSharpSubjectMatchesStripBoundariesAndReusesPool() {
        val width = 64
        val height = 64
        val total = width * height
        val srcRgb = FloatArray(total * 3)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val v = if (x % 2 == 0) 0.9f else 0.1f
                val base = (y * width + x) * 3
                srcRgb[base] = v
                srcRgb[base + 1] = v
                srcRgb[base + 2] = v
            }
        }
        val depthMap = DepthMapBuffer(
            width = width,
            height = height,
            depth = FloatArray(total) { idx -> if (idx % width < width / 2) 0.9f else 0.1f },
        )
        val lensBlur = LensBlurAdjustments(blurAmount = 75f, focalDepth = 0.9f, focusRange = 15f)
        val pool = PreviewBufferPool()

        val fullDst = FloatArray(total * 3)
        OpticalDepthBlurProcessor.applyLensBlurRows(
            srcRgb = srcRgb,
            dstRgb = fullDst,
            width = width,
            readRows = height,
            startRow = 0,
            endRowExclusive = height,
            interiorStartRow = 0,
            globalStartRow = 0,
            fullImageHeight = height,
            lensBlur = lensBlur,
            depthMap = depthMap,
            workingColorSpace = WorkingColorSpace.SRGB,
            resolutionScale = 1f,
            bufferPool = pool,
            forceHalfResGather = true,
        )
        assertTrue(pool.floatAllocations > 0)

        // Compare against strip-split rendering across row 32 seam
        val stripDst = FloatArray(total * 3)
        val stripMid = 32
        val halo = OpticalDepthBlurProcessor.computeHaloRows(lensBlur, 1f)

        val s1ReadEnd = (stripMid + halo).coerceAtMost(height)
        val s1In = srcRgb.copyOfRange(0, s1ReadEnd * width * 3)
        val s1Out = FloatArray(s1ReadEnd * width * 3)
        OpticalDepthBlurProcessor.applyLensBlurRows(
            srcRgb = s1In,
            dstRgb = s1Out,
            width = width,
            readRows = s1ReadEnd,
            startRow = 0,
            endRowExclusive = stripMid,
            interiorStartRow = 0,
            globalStartRow = 0,
            fullImageHeight = height,
            lensBlur = lensBlur,
            depthMap = depthMap,
            workingColorSpace = WorkingColorSpace.SRGB,
            resolutionScale = 1f,
            bufferPool = pool,
            forceHalfResGather = true,
        )
        System.arraycopy(s1Out, 0, stripDst, 0, stripMid * width * 3)

        val s2ReadStart = (stripMid - halo).coerceAtLeast(0)
        val s2ReadRows = height - s2ReadStart
        val s2InteriorStart = stripMid - s2ReadStart
        val s2In = srcRgb.copyOfRange(s2ReadStart * width * 3, height * width * 3)
        val s2Out = FloatArray(s2ReadRows * width * 3)
        OpticalDepthBlurProcessor.applyLensBlurRows(
            srcRgb = s2In,
            dstRgb = s2Out,
            width = width,
            readRows = s2ReadRows,
            startRow = s2InteriorStart,
            endRowExclusive = s2ReadRows,
            interiorStartRow = s2InteriorStart,
            globalStartRow = stripMid,
            fullImageHeight = height,
            lensBlur = lensBlur,
            depthMap = depthMap,
            workingColorSpace = WorkingColorSpace.SRGB,
            resolutionScale = 1f,
            bufferPool = pool,
            forceHalfResGather = true,
        )
        System.arraycopy(s2Out, s2InteriorStart * width * 3, stripDst, stripMid * width * 3, (height - stripMid) * width * 3)

        assertTrue(pool.floatReuses > 0)
        var maxDelta = 0f
        for (i in fullDst.indices) {
            val d = abs(fullDst[i] - stripDst[i])
            if (d > maxDelta) maxDelta = d
        }
        assertTrue("Expected zero strip seam for half-res bokeh, maxDelta=$maxDelta", maxDelta <= 1e-5f)

        // Sharp subject (left half) remains sharp while out-of-focus background (right half) blurs smoothly
        val sharpSampleA = fullDst[(32 * width + 10) * 3]
        val sharpSampleB = fullDst[(32 * width + 11) * 3]
        val bgSampleA = fullDst[(32 * width + 48) * 3]
        val bgSampleB = fullDst[(32 * width + 49) * 3]
        assertTrue(abs(sharpSampleA - sharpSampleB) > 0.6f)
        assertTrue(abs(bgSampleA - bgSampleB) < 0.05f)
    }
}
