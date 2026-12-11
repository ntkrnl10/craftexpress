package com.craftexpress.app.editing.geometry

import com.craftexpress.app.editing.geometry.GeometryMath.CropHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GeometryMathTest {

    @Test
    fun identityGeometryPreservesDimensionsAndReportsIdentity() {
        val geo = GeometryAdjustments.Default
        assertTrue(geo.isIdentity)
        assertEquals(4000 to 3000, GeometryMath.computeOutputDimensions(4000, 3000, geo))
        val bounds = GeometryMath.computeSourceBoundingRect(4000, 3000, geo)
        assertEquals(GeometryMath.IntRect(0, 0, 4000, 3000), bounds)
    }

    @Test
    fun rotationsComposeCorrectlyAndSwapDimensionsOnQuarterTurns() {
        val geo1 = GeometryMath.rotateClockwise(GeometryAdjustments.Default)
        assertEquals(1, geo1.normalizedQuarterTurns)
        assertEquals(90, geo1.rotationDegrees)
        assertEquals(3000 to 4000, GeometryMath.computeOutputDimensions(4000, 3000, geo1))

        // 4 clockwise steps return cleanly to identity
        var current = GeometryAdjustments(
            cropRect = CropRect(0.1f, 0.2f, 0.8f, 0.9f),
            flipHorizontal = true,
            straightenDegrees = 7.5f,
            aspectRatioPreset = AspectRatioPreset.FOUR_BY_FIVE,
        )
        repeat(4) {
            current = GeometryMath.rotateClockwise(current)
        }
        assertEquals(0, current.normalizedQuarterTurns)
        assertTrue(current.flipHorizontal)
        assertFalse(current.flipVertical)
        assertEquals(7.5f, current.straightenDegrees, 1e-4f)
        assertEquals(0.1f, current.cropRect.left, 1e-4f)
        assertEquals(0.2f, current.cropRect.top, 1e-4f)
        assertEquals(0.8f, current.cropRect.right, 1e-4f)
        assertEquals(0.9f, current.cropRect.bottom, 1e-4f)

        // CW followed by CCW cancels out
        val cwThenCcw = GeometryMath.rotateCounterClockwise(
            GeometryMath.rotateClockwise(current),
        )
        assertEquals(current.normalizedQuarterTurns, cwThenCcw.normalizedQuarterTurns)
        assertEquals(current.flipHorizontal, cwThenCcw.flipHorizontal)
        assertEquals(current.flipVertical, cwThenCcw.flipVertical)
        assertEquals(current.cropRect.left, cwThenCcw.cropRect.left, 1e-4f)
        assertEquals(current.cropRect.top, cwThenCcw.cropRect.top, 1e-4f)
    }

    @Test
    fun flipsAreSelfInverseAndInvertStraightenSign() {
        val initial = GeometryAdjustments(
            straightenDegrees = 12f,
            cropRect = CropRect(0.1f, 0.2f, 0.6f, 0.8f),
        )
        val flippedH = GeometryMath.toggleFlipHorizontal(initial)
        assertTrue(flippedH.flipHorizontal)
        assertEquals(-12f, flippedH.straightenDegrees, 1e-4f)
        assertEquals(0.4f, flippedH.cropRect.left, 1e-4f)
        assertEquals(0.9f, flippedH.cropRect.right, 1e-4f)

        val unflippedH = GeometryMath.toggleFlipHorizontal(flippedH)
        assertEquals(initial.flipHorizontal, unflippedH.flipHorizontal)
        assertEquals(initial.straightenDegrees, unflippedH.straightenDegrees, 1e-4f)
        assertEquals(initial.cropRect.left, unflippedH.cropRect.left, 1e-4f)
        assertEquals(initial.cropRect.right, unflippedH.cropRect.right, 1e-4f)

        val flippedV = GeometryMath.toggleFlipVertical(initial)
        assertTrue(flippedV.flipVertical)
        assertEquals(0.2f, flippedV.cropRect.top, 1e-4f)
        assertEquals(0.8f, flippedV.cropRect.bottom, 1e-4f)
    }

    @Test
    fun straightenClampsCropInsideRotatedBoundsWithZeroEmptyCorners() {
        val angles = listOf(-45f, -30f, -15f, -5.5f, 3.2f, 15f, 30f, 45f)
        for (angle in angles) {
            val constrained = GeometryMath.constrainCropToRotatedBounds(
                crop = CropRect.Full,
                baseWidth = 4000,
                baseHeight = 3000,
                straightenDegrees = angle,
            )
            assertTrue(
                "Crop corners escaped bounds at $angle°: $constrained",
                GeometryMath.isCropWithinRotatedBounds(constrained, 4000, 3000, angle),
            )
            // Original 4:3 aspect ratio preserved when shrinking full rect under straighten
            val outAspect = (constrained.width * 4000f) / (constrained.height * 3000f)
            assertEquals(4f / 3f, outAspect, 0.01f)
        }

        // Off-center crop near top-left edge is pulled cleanly inside rotated bounds
        val offCenter = CropRect(0f, 0f, 0.5f, 0.5f)
        val clamped = GeometryMath.constrainCropToRotatedBounds(offCenter, 4000, 3000, 20f)
        assertTrue(GeometryMath.isCropWithinRotatedBounds(clamped, 4000, 3000, 20f))
    }

    @Test
    fun aspectRatioPresetsLockPixelRatioAndSupportOrientationFlip() {
        val square = GeometryMath.applyAspectRatio(
            geometry = GeometryAdjustments.Default,
            preset = AspectRatioPreset.SQUARE,
            inverted = false,
            sourceWidth = 4000,
            sourceHeight = 3000,
        )
        val (sqW, sqH) = GeometryMath.computeOutputDimensions(4000, 3000, square)
        assertEquals(sqW, sqH)

        val ratio4by5 = GeometryMath.applyAspectRatio(
            geometry = GeometryAdjustments.Default,
            preset = AspectRatioPreset.FOUR_BY_FIVE,
            inverted = false,
            sourceWidth = 4000,
            sourceHeight = 3000,
        )
        val (w45, h45) = GeometryMath.computeOutputDimensions(4000, 3000, ratio4by5)
        assertEquals(0.8f, w45.toFloat() / h45.toFloat(), 0.01f)

        val ratio5by4 = GeometryMath.applyAspectRatio(
            geometry = ratio4by5,
            preset = AspectRatioPreset.FOUR_BY_FIVE,
            inverted = true,
            sourceWidth = 4000,
            sourceHeight = 3000,
        )
        val (w54, h54) = GeometryMath.computeOutputDimensions(4000, 3000, ratio5by4)
        assertEquals(1.25f, w54.toFloat() / h54.toFloat(), 0.01f)
    }

    @Test
    fun draggingHandlesRespectsMinimumSizeAspectLockAndRotatedBounds() {
        val squareStart = GeometryMath.applyAspectRatio(
            geometry = GeometryAdjustments(
                straightenDegrees = 10f,
                cropRect = CropRect(0.2f, 0.2f, 0.8f, 0.8f),
            ),
            preset = AspectRatioPreset.SQUARE,
            inverted = false,
            sourceWidth = 4000,
            sourceHeight = 3000,
        ).cropRect
        val draggedCorner = GeometryMath.dragCropHandle(
            initial = squareStart,
            handle = CropHandle.BOTTOM_RIGHT,
            deltaNormX = 0.4f,
            deltaNormY = 0.4f,
            baseWidth = 4000,
            baseHeight = 3000,
            straightenDegrees = 10f,
            lockedAspectRatio = 1f,
        )
        assertTrue(GeometryMath.isCropWithinRotatedBounds(draggedCorner, 4000, 3000, 10f))
        val ratio = (draggedCorner.width * 4000f) / (draggedCorner.height * 3000f)
        assertEquals(1f, ratio, 0.02f)

        // Collapse attempt stops at MIN_SIZE without inverting
        val collapsed = GeometryMath.dragCropHandle(
            initial = CropRect(0.2f, 0.2f, 0.8f, 0.8f),
            handle = CropHandle.LEFT,
            deltaNormX = 0.9f,
            deltaNormY = 0f,
            baseWidth = 4000,
            baseHeight = 3000,
            straightenDegrees = 0f,
            lockedAspectRatio = null,
        )
        assertTrue(collapsed.width >= CropRect.MIN_SIZE - 1e-5f)
        assertTrue(collapsed.right > collapsed.left)
    }

    @Test
    fun sourceBoundingRectInverseMapsRotatedAndFlippedCropsSafely() {
        val geo = GeometryAdjustments(
            rotationQuarterTurns = 1,
            flipHorizontal = true,
            straightenDegrees = 8f,
            cropRect = CropRect(0.25f, 0.25f, 0.75f, 0.75f),
        )
        val bounds = GeometryMath.computeSourceBoundingRect(4000, 3000, geo, marginPx = 2)
        assertTrue(bounds.left >= 0 && bounds.top >= 0)
        assertTrue(bounds.right <= 4000 && bounds.bottom <= 3000)
        assertTrue(bounds.width in 1000..3000)
        assertTrue(bounds.height in 1000..4000)
        assertTrue(abs(GeometryMath.quantizeStraightenDegrees(0.2f)) == 0f)
    }

    @Test
    fun perspectiveDefaultsClampAndSafeScaleCoversViewportWithZeroBlackWedges() {
        val defaults = GeometryAdjustments.Default
        assertEquals(0f, defaults.verticalPerspective, 1e-6f)
        assertEquals(0f, defaults.horizontalPerspective, 1e-6f)
        assertFalse(defaults.hasPerspective)

        val clamped = GeometryAdjustments(verticalPerspective = 80f, horizontalPerspective = -72f).validated()
        assertEquals(GeometryAdjustments.MAX_PERSPECTIVE, clamped.verticalPerspective, 1e-5f)
        assertEquals(GeometryAdjustments.MIN_PERSPECTIVE, clamped.horizontalPerspective, 1e-5f)
        assertTrue(clamped.hasPerspective)
        assertFalse(clamped.isIdentity)

        val snapped = GeometryMath.applyPerspective(defaults, verticalPerspective = 0.2f, horizontalPerspective = -15.44f)
        assertEquals(0f, snapped.verticalPerspective, 1e-6f)
        assertEquals(-15.4f, snapped.horizontalPerspective, 1e-4f)

        val combos = listOf(-45f to 0f, 45f to 0f, 0f to -45f, 0f to 45f, 45f to 45f, -45f to 30f)
        val w = 1600f
        val h = 1200f
        for ((v, horiz) in combos) {
            val safeQuad = GeometryMath.computeSafePerspectiveQuad(w, h, v, horiz)
            assertTrue("TL outside safe quad at ($v,$horiz)", GeometryMath.isPointInConvexQuad(0f, 0f, safeQuad))
            assertTrue("TR outside safe quad at ($v,$horiz)", GeometryMath.isPointInConvexQuad(w, 0f, safeQuad))
            assertTrue("BR outside safe quad at ($v,$horiz)", GeometryMath.isPointInConvexQuad(w, h, safeQuad))
            assertTrue("BL outside safe quad at ($v,$horiz)", GeometryMath.isPointInConvexQuad(0f, h, safeQuad))
        }

        val sourceRect = GeometryMath.computeSourceBoundingRect(4000, 3000, clamped)
        assertEquals(GeometryMath.IntRect(0, 0, 4000, 3000), sourceRect)
    }
}
