package com.craftexpress.app.editing.curve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ToneCurveMathTest {

    @Test
    fun identityCurvesBypassCleanly() {
        val lut = ToneCurveMath.buildCompositeLut(ToneCurveAdjustments.Default)
        assertTrue(lut.isIdentity)
        val compiled = ToneCurveMath.compileChannel(ToneCurveAdjustments.IdentityPoints)
        assertTrue(compiled.isIdentity)

        for (i in 0..20) {
            val x = i / 20f
            assertEquals(x, ToneCurveMath.evaluate(compiled, x), 1e-6f)
        }
    }

    @Test
    fun monotoneCubicInterpolationPreventsOvershootOnFlatAndSteepSegments() {
        // Contains a flat plateau [0.30..0.60] at y=0.25 followed by steep climb to (1.0, 1.0)
        val points = listOf(
            CurvePoint(0f, 0f),
            CurvePoint(0.30f, 0.25f),
            CurvePoint(0.60f, 0.25f),
            CurvePoint(1f, 1f),
        )
        val compiled = ToneCurveMath.compileChannel(points)
        assertFalse(compiled.isIdentity)

        // Flat plateau must stay at exactly 0.25 with zero ringing/overshoot
        for (i in 30..60) {
            val y = ToneCurveMath.evaluate(compiled, i / 100f)
            assertEquals(0.25f, y, 1e-5f)
        }

        // Entire curve must remain monotonically non-decreasing
        var prev = -1f
        for (i in 0..200) {
            val y = ToneCurveMath.evaluate(compiled, i / 200f)
            assertTrue("Non-monotonic drop at step $i: $y < $prev", y >= prev - 1e-6f)
            assertTrue("Out of bounds [0,1]: $y", y in 0f..1f)
            prev = y
        }
    }

    @Test
    fun liftedAndCrushedEndpointsAnchorAtBoundariesAndMatchCompositeLut() {
        val curves = ToneCurveAdjustments(
            rgb = listOf(
                CurvePoint(0f, 0.08f),
                CurvePoint(0.25f, 0.20f),
                CurvePoint(0.75f, 0.85f),
                CurvePoint(1f, 0.94f),
            ),
            red = listOf(
                CurvePoint(0f, 0f),
                CurvePoint(0.5f, 0.60f),
                CurvePoint(1f, 1f),
            ),
        )
        val rgbCompiled = ToneCurveMath.compileChannel(curves.rgb)
        val redCompiled = ToneCurveMath.compileChannel(curves.red)
        val lut = ToneCurveMath.buildCompositeLut(curves)

        assertEquals(0.08f, ToneCurveMath.sampleLut(lut.g, 0f), 1e-4f)
        assertEquals(0.94f, ToneCurveMath.sampleLut(lut.g, 1f), 1e-4f)

        for (i in 0..100) {
            val x = i / 100f
            val master = ToneCurveMath.evaluate(rgbCompiled, x)
            val expectedR = ToneCurveMath.evaluate(redCompiled, master)
            val actualR = ToneCurveMath.sampleLut(lut.r, x)
            assertTrue("LUT error too high at x=$x: ${abs(expectedR - actualR)}", abs(expectedR - actualR) < 0.01f)
        }

        // Out-of-gamut extended values preserve headroom without clipping to [0, 1]
        val extendedHigh = ToneCurveMath.sampleLut(lut.g, 1.15f)
        assertTrue(extendedHigh > 1.0f)
    }

    @Test
    fun addMoveRemoveEnforcePointSpacingBoundsAndEndpointReset() {
        var curves = ToneCurveAdjustments.Default
        val (added, idx) = curves.addPoint(ToneCurveChannel.RGB, 0.5f, 0.65f)
        curves = added
        assertEquals(1, idx)
        assertEquals(3, curves.rgb.size)

        // Attempt to drag point past neighbor clamps strictly by MIN_POINT_SPACING
        curves = curves.movePoint(ToneCurveChannel.RGB, 1, 0f, 0.7f)
        assertTrue(curves.rgb[1].x >= ToneCurveAdjustments.MIN_POINT_SPACING - 1e-5f)

        // Adding too close horizontally snaps to existing point instead of creating duplicate
        val (_, snappedIdx) = curves.addPoint(ToneCurveChannel.RGB, curves.rgb[1].x + 0.005f, 0.4f)
        assertEquals(1, snappedIdx)

        // Removing interior point restores 2-point curve
        curves = curves.removePoint(ToneCurveChannel.RGB, 1)
        assertEquals(2, curves.rgb.size)

        // Adding more than MAX_POINTS_PER_CHANNEL caps cleanly at 16
        for (i in 1..25) {
            curves = curves.addPoint(ToneCurveChannel.RGB, i / 26f, i / 26f).first
        }
        assertTrue(curves.rgb.size <= ToneCurveAdjustments.MAX_POINTS_PER_CHANNEL)
    }
}
