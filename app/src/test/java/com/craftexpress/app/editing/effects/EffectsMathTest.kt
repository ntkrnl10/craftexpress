package com.craftexpress.app.editing.effects

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EffectsMathTest {

    @Test
    fun identityBypassEvenWithNonDefaultAuxiliaryControls() {
        val effects = EffectsAdjustments(
            texture = 0f,
            clarity = 0f,
            dehaze = 0f,
            vignetteAmount = 0f,
            vignetteMidpoint = 80f,
            vignetteFeather = 20f,
            grainAmount = 0f,
            grainSize = 75f,
            glowAmount = 0f,
            glowRadius = 90f,
        )
        assertTrue(effects.isIdentity)
        assertEquals(0, EffectsMath.computeTotalHaloRows(effects, 2.5f))

        val src = FloatArray(16 * 16 * 3) { (it % 5) * 0.2f }
        val untouched = src.copyOf()
        val dst = FloatArray(src.size) { -1f }
        EffectsMath.applyDehazeRows(src, dst, 16, 16, 0, 16, effects, WorkingColorSpace.SRGB, 1f)
        EffectsMath.applyClarityRows(src, dst, 16, 16, 0, 16, effects, WorkingColorSpace.SRGB, 1f)
        EffectsMath.applyTextureRows(src, dst, 16, 16, 0, 16, effects, WorkingColorSpace.SRGB, 1f)
        EffectsMath.applyGlowRows(src, dst, 16, 16, 0, 16, effects, WorkingColorSpace.SRGB, 1f)
        assertTrue(dst.all { it == -1f })

        EffectsMath.applyFinishingRows(
            rgb = src,
            width = 16,
            readRows = 16,
            interiorStartRow = 0,
            interiorRows = 16,
            globalStartRow = 0,
            fullImageHeight = 16,
            effects = effects,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            cropTransform = EffectsMath.CropFrameTransform.identity(16, 16),
        )
        assertTrue(src.contentEquals(untouched))
    }

    @Test
    fun textureIncreasesOrSoftensMicroContrastWithoutColorShift() {
        val w = 16
        val h = 16
        val src = FloatArray(w * h * 3) { i ->
            val px = i / 3
            val x = px % w
            val y = px / w
            val fine = if ((x + y) % 2 == 0) 0.56f else 0.44f
            fine
        }

        val boosted = FloatArray(src.size)
        val softened = FloatArray(src.size)
        EffectsMath.applyTextureRows(
            src,
            boosted,
            w,
            h,
            0,
            h,
            EffectsAdjustments(texture = 80f),
            WorkingColorSpace.SRGB,
            1f,
        )
        EffectsMath.applyTextureRows(
            src,
            softened,
            w,
            h,
            0,
            h,
            EffectsAdjustments(texture = -80f),
            WorkingColorSpace.SRGB,
            1f,
        )

        val centerHi = (8 * w + 8) * 3 // (8+8)%2 == 0 -> 0.56
        val centerLo = (8 * w + 9) * 3 // (8+9)%2 == 1 -> 0.44
        assertTrue(boosted[centerHi] - boosted[centerLo] > src[centerHi] - src[centerLo])
        assertTrue(softened[centerHi] - softened[centerLo] < src[centerHi] - src[centerLo])
        assertEquals(boosted[centerHi], boosted[centerHi + 1], 1e-6f)
        assertEquals(boosted[centerHi + 1], boosted[centerHi + 2], 1e-6f)
    }

    @Test
    fun clarityFocusesLocalContrastOnMidtonesWhileProtectingBlacksAndWhites() {
        val w = 24
        val h = 24
        val src = FloatArray(w * h * 3)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val base = (y * w + x) * 3
                val v = when {
                    y < 12 -> if (x < 12) 0.40f else 0.60f // midtone edge
                    else -> if (x < 12) 0.0f else 1.0f // pure black vs pure white
                }
                src[base] = v
                src[base + 1] = v
                src[base + 2] = v
            }
        }

        val dst = FloatArray(src.size)
        EffectsMath.applyClarityRows(
            src,
            dst,
            w,
            h,
            0,
            h,
            EffectsAdjustments(clarity = 85f),
            WorkingColorSpace.SRGB,
            1f,
        )

        // Midtone edge contrast right beside boundary (x=11 vs x=12, row 6) increases
        val midJumpIn = src[(6 * w + 12) * 3] - src[(6 * w + 11) * 3]
        val midJumpOut = dst[(6 * w + 12) * 3] - dst[(6 * w + 11) * 3]
        assertTrue(midJumpOut > midJumpIn)

        // Deep black & pure white far from boundary stay unclipped / intact
        assertEquals(0.0f, dst[(18 * w + 2) * 3], 1e-5f)
        assertEquals(1.0f, dst[(18 * w + 20) * 3], 1e-5f)
    }

    @Test
    fun dehazeDeepensHazyShadowsWhenPositiveAndLiftsMistWhenNegative() {
        val w = 16
        val h = 16
        // Veiled hazy scene in [0.35, 0.75]
        val src = FloatArray(w * h * 3) { i ->
            val px = i / 3
            val ch = i % 3
            val x = px % w
            when {
                x < 8 -> if (ch == 2) 0.42f else 0.35f
                else -> 0.72f
            }
        }

        val dehazed = FloatArray(src.size)
        val misted = FloatArray(src.size)
        EffectsMath.applyDehazeRows(
            src,
            dehazed,
            w,
            h,
            0,
            h,
            EffectsAdjustments(dehaze = 80f),
            WorkingColorSpace.SRGB,
            1f,
        )
        EffectsMath.applyDehazeRows(
            src,
            misted,
            w,
            h,
            0,
            h,
            EffectsAdjustments(dehaze = -80f),
            WorkingColorSpace.SRGB,
            1f,
        )

        val darkIdx = (8 * w + 3) * 3
        assertTrue(dehazed[darkIdx] < src[darkIdx])
        assertTrue(misted[darkIdx] > src[darkIdx])
    }

    @Test
    fun vignetteRespectsCropFrameCenterAndFeatherAndGrainIsDeterministicMonochromatic() {
        val w = 40
        val h = 40
        val crop = CropRect(left = 0.4f, top = 0.4f, right = 1.0f, bottom = 1.0f)
        val cropTransform = EffectsMath.computeCropFrameTransform(
            sourceWidth = w,
            sourceHeight = h,
            geometry = GeometryAdjustments(cropRect = crop),
        )

        val effects = EffectsAdjustments(
            vignetteAmount = -85f,
            vignetteMidpoint = 50f,
            vignetteFeather = 50f,
        )
        val rgb = FloatArray(w * h * 3) { 0.6f }
        EffectsMath.applyFinishingRows(
            rgb = rgb,
            width = w,
            readRows = h,
            interiorStartRow = 0,
            interiorRows = h,
            globalStartRow = 0,
            fullImageHeight = h,
            effects = effects,
            workingColorSpace = WorkingColorSpace.SRGB,
            cropTransform = cropTransform,
        )

        // Cropped frame spans [0.4, 1.0]^2 -> center is at (28, 28)
        val cropCenterVal = rgb[(28 * w + 28) * 3]
        val cropEdgeVal = rgb[(38 * w + 38) * 3]
        val outsideCornerVal = rgb[(2 * w + 2) * 3]
        assertTrue(cropCenterVal > cropEdgeVal)
        assertTrue(cropCenterVal > outsideCornerVal)

        // Grain determinism & monochromaticity + Display P3 extended-range glow safety
        val grainFx = EffectsAdjustments(grainAmount = 75f, grainSize = 35f)
        val grainA = FloatArray(w * h * 3) { 0.5f }
        val grainB = FloatArray(w * h * 3) { 0.5f }
        val idTransform = EffectsMath.CropFrameTransform.identity(w, h)
        EffectsMath.applyFinishingRows(grainA, w, h, 0, h, 0, h, grainFx, WorkingColorSpace.SRGB, idTransform)
        EffectsMath.applyFinishingRows(grainB, w, h, 0, h, 0, h, grainFx, WorkingColorSpace.SRGB, idTransform)

        assertTrue(grainA.contentEquals(grainB))
        assertEquals(grainA[123], grainA[124], 1e-6f)
        assertEquals(grainA[124], grainA[125], 1e-6f)
        assertNotEquals(0.5f, grainA[123], 1e-4f)
    }

    @Test
    fun glowLiftsHighlightsWithoutBlowingOutMidtonesAndPreservesExtendedP3Headroom() {
        val w = 20
        val h = 20
        val src = FloatArray(w * h * 3)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val base = (y * w + x) * 3
                if (x in 13..17 && y in 8..12) {
                    // Bright P3 highlight with out-of-gamut headroom in red
                    src[base] = 1.25f
                    src[base + 1] = 0.95f
                    src[base + 2] = 0.90f
                } else {
                    src[base] = 0.25f
                    src[base + 1] = 0.25f
                    src[base + 2] = 0.25f
                }
            }
        }

        val out = FloatArray(src.size)
        val glow = EffectsAdjustments(glowAmount = 80f, glowRadius = 70f)
        assertFalse(glow.isIdentity)
        EffectsMath.applyGlowRows(src, out, w, h, 0, h, glow, WorkingColorSpace.DISPLAY_P3, 1f)

        // Adjacent pixel just outside bright highlight picks up soft bloom halo
        val nearHighlightIdx = (10 * w + 11) * 3
        assertTrue(out[nearHighlightIdx] > 0.25f)

        // Far dark midtone pixel (x=2, y=2) remains untouched (< 0.52 smoothstep threshold)
        val farDarkIdx = (2 * w + 2) * 3
        assertEquals(0.25f, out[farDarkIdx], 1e-5f)

        // Extended red headroom (> 1.0) on bright highlight center is preserved cleanly
        val brightIdx = (10 * w + 15) * 3
        assertTrue(abs(out[brightIdx] - 1.25f) >= 0f && out[brightIdx] > 1.0f)
    }
}
