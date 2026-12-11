package com.craftexpress.app.editing.vision

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.export.StripPixelEditProcessor
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.pipeline.CpuPixelEditProcessor
import com.craftexpress.app.editing.pipeline.OutputQuantizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HarmonixVisionProcessorTest {

    @Test
    fun defaultVisionAdjustmentsIsBitExactNoOp() {
        val width = 16
        val height = 16
        val source = IntArray(width * height) { i ->
            val a = (200 + (i % 56)) and 0xFF
            val r = (i * 19) and 0xFF
            val g = (i * 37 + 40) and 0xFF
            val b = (i * 53 + 90) and 0xFF
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        val dest = IntArray(source.size)

        HarmonixVisionProcessor.applyToArgbPixels(
            source = source,
            destination = dest,
            width = width,
            height = height,
            vision = HarmonixVisionAdjustments.Default,
        )
        assertArrayEquals(source, dest)

        // Inactive non-default settings (e.g., lookStrength=0, halationIntensity=0) must also be bit-exact no-op
        val inactive = HarmonixVisionAdjustments(
            toneMapper = VisionToneMapper.NONE,
            lookProfile = VisionLookProfile.CINE_WARM,
            lookStrength = 0f,
            highlightRollOff = 0f,
            halationIntensity = 0f,
            halationThreshold = 0.65f,
            halationRadius = 60f,
            referenceMatch = ReferenceColorStats(0.5f, 0.1f, 0.05f, 0.02f, 0.05f, 0.02f),
            referenceMatchStrength = 0f,
        )
        val destInactive = IntArray(source.size)
        HarmonixVisionProcessor.applyToArgbPixels(
            source = source,
            destination = destInactive,
            width = width,
            height = height,
            vision = inactive,
        )
        assertArrayEquals(source, destInactive)
    }

    @Test
    fun agxNeutralAndPunchCompressHighlightsSmoothlyWithoutClippingOrInversion() {
        val levels = floatArrayOf(0.05f, 0.18f, 0.50f, 1.0f, 2.0f, 5.0f, 10.0f)
        val out = FloatArray(3)

        for (mapper in listOf(VisionToneMapper.AGX_NEUTRAL, VisionToneMapper.AGX_PUNCH, VisionToneMapper.FILMIC_SOFT)) {
            var prev = -1f
            for (v in levels) {
                HarmonixVisionProcessor.applyToneMappingLinear(
                    rIn = v,
                    gIn = v,
                    bIn = v,
                    toneMapper = mapper,
                    highlightRollOff = 40f,
                    outLinearRgb = out,
                )
                assertTrue("$mapper output out of range at $v: ${out[0]}", out[0] in 0f..1f)
                assertTrue("$mapper not monotonic at $v: prev=$prev cur=${out[0]}", out[0] > prev)
                assertEquals(out[0], out[1], 1e-4f)
                assertEquals(out[1], out[2], 1e-4f)
                prev = out[0]
            }

            // Extreme saturated highlight (bright red primary) stays ordered R >= G >= B without hue inversion
            HarmonixVisionProcessor.applyToneMappingLinear(
                rIn = 8.0f,
                gIn = 0.6f,
                bIn = 0.1f,
                toneMapper = mapper,
                highlightRollOff = 50f,
                outLinearRgb = out,
            )
            assertTrue(out[0] in 0f..1f && out[1] in 0f..1f && out[2] in 0f..1f)
            assertTrue("Expected R >= G >= B for $mapper, got ${out.contentToString()}", out[0] >= out[1] && out[1] >= out[2])
        }
    }

    @Test
    fun halationAddsWarmRedDominantGlowAroundBrightSquareWhileLeavingDarkEdgesUntouched() {
        val width = 41
        val height = 41
        val source = IntArray(width * height) { 0xFF000000.toInt() }

        // 5x5 pure white square in center (18..22, 18..22)
        for (y in 18..22) {
            for (x in 18..22) {
                source[y * width + x] = 0xFFFFFFFF.toInt()
            }
        }

        val dest = IntArray(source.size)
        HarmonixVisionProcessor.applyToArgbPixels(
            source = source,
            destination = dest,
            width = width,
            height = height,
            vision = HarmonixVisionAdjustments(
                halationIntensity = 85f,
                halationThreshold = 0.70f,
                halationRadius = 35f,
            ),
            quantizationMode = OutputQuantizer.QuantizationMode.NEAREST,
        )

        // Adjacent pixel just outside the bright square receives warm red-dominant halation (R > G > B)
        val adjacent = dest[20 * width + 16]
        val adjR = (adjacent ushr 16) and 0xFF
        val adjG = (adjacent ushr 8) and 0xFF
        val adjB = adjacent and 0xFF
        assertTrue("Expected warm halation glow at adjacent pixel, got R=$adjR G=$adjG B=$adjB", adjR > 10)
        assertTrue("Expected red-dominant halation R > G > B, got R=$adjR G=$adjG B=$adjB", adjR > adjG && adjG >= adjB)

        // Far corner (0, 0) beyond halation radius remains strictly black
        assertEquals(0xFF000000.toInt(), dest[0])
        assertEquals(0xFF000000.toInt(), dest[(height - 1) * width + (width - 1)])
    }

    @Test
    fun referenceColorMatchShiftsNeutralImageTowardWarmAndCoolReferences() {
        val width = 24
        val height = 24
        val neutral = IntArray(width * height) { 0xFF808080.toInt() }

        // Warm reference image (amber/peach)
        val warmRefPixels = IntArray(64) { i ->
            val r = (210 + (i % 20)).coerceIn(0, 255)
            val g = (145 + (i % 15)).coerceIn(0, 255)
            val b = (85 + (i % 15)).coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val warmStats = ReferenceColorMatchAnalyzer.extractStatsFromArgbPixels(warmRefPixels, label = "Warm")
        assertTrue(warmStats.meanA > 0f || warmStats.meanB > 0f)

        val warmOut = IntArray(neutral.size)
        HarmonixVisionProcessor.applyToArgbPixels(
            source = neutral,
            destination = warmOut,
            width = width,
            height = height,
            vision = HarmonixVisionAdjustments(
                referenceMatch = warmStats,
                referenceMatchStrength = 100f,
            ),
            quantizationMode = OutputQuantizer.QuantizationMode.NEAREST,
        )
        val wR = (warmOut[0] ushr 16) and 0xFF
        val wB = warmOut[0] and 0xFF
        assertTrue("Expected warm transfer R > B, got R=$wR B=$wB", wR > wB)

        // Cool reference image (blue/teal)
        val coolRefPixels = IntArray(64) { i ->
            val r = (75 + (i % 15)).coerceIn(0, 255)
            val g = (140 + (i % 15)).coerceIn(0, 255)
            val b = (220 + (i % 20)).coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val coolStats = ReferenceColorMatchAnalyzer.extractStatsFromArgbPixels(coolRefPixels, label = "Cool")
        assertTrue(coolStats.meanB < 0f)

        val coolOut = IntArray(neutral.size)
        HarmonixVisionProcessor.applyToArgbPixels(
            source = neutral,
            destination = coolOut,
            width = width,
            height = height,
            vision = HarmonixVisionAdjustments(
                referenceMatch = coolStats,
                referenceMatchStrength = 100f,
            ),
            quantizationMode = OutputQuantizer.QuantizationMode.NEAREST,
        )
        val cR = (coolOut[0] ushr 16) and 0xFF
        val cB = coolOut[0] and 0xFF
        assertTrue("Expected cool transfer B > R, got R=$cR B=$cB", cB > cR)
    }

    @Test
    fun cpuBufferAndStripExportMatchBitForBitWithAgxHalationAndReferenceMatch() = runTest {
        val width = 49
        val height = 43
        val source = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            val a = (200 + (idx % 56)) and 0xFF
            val brightCenter = (x in 18..26 && y in 16..24)
            val r = if (brightCenter) 252 else (40 + (x * 7 + y * 5) % 140)
            val g = if (brightCenter) 248 else (35 + (x * 11 + y * 3) % 130)
            val b = if (brightCenter) 245 else (45 + (x * 3 + y * 13) % 135)
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        val refStats = ReferenceColorStats(
            meanL = 0.62f,
            stdL = 0.16f,
            meanA = 0.04f,
            stdA = 0.04f,
            meanB = 0.07f,
            stdB = 0.05f,
            label = "Golden",
        )
        val adjustments = EditAdjustments(
            exposure = 0.25f,
            detail = DetailAdjustments(sharpening = 35f),
            effects = EffectsAdjustments(clarity = 20f, glowAmount = 30f, glowRadius = 40f),
            vision = HarmonixVisionAdjustments(
                toneMapper = VisionToneMapper.AGX_PUNCH,
                lookProfile = VisionLookProfile.CINE_WARM,
                lookStrength = 70f,
                highlightRollOff = 35f,
                halationIntensity = 65f,
                halationThreshold = 0.72f,
                halationRadius = 35f,
                referenceMatch = refStats,
                referenceMatchStrength = 60f,
            ),
        )

        val expected = IntArray(source.size)
        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = expected,
            width = width,
            height = height,
            adjustments = adjustments,
            workingColorSpace = WorkingColorSpace.SRGB,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )

        val actual = source.copyOf()
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            stripHeight = 5, // Intentionally much smaller than halation + glow halo
            adjustments = adjustments,
            workingColorSpace = WorkingColorSpace.SRGB,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
            readStrip = { y, rows, buf ->
                System.arraycopy(actual, y * width, buf, 0, rows * width)
            },
            writeStrip = { y, rows, buf ->
                System.arraycopy(buf, 0, actual, y * width, rows * width)
            },
            dispatcher = Dispatchers.Unconfined,
        )

        assertArrayEquals(expected, actual)
    }
}
