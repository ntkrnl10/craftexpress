package com.craftexpress.app.editing.face

import com.craftexpress.app.editing.retouch.NormalizedPoint
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceDetectionHardeningTest {

    @Test
    fun paddedBorderCoordinateUnmappingRestoresCanonicalCoordinates() {
        val origW = 600
        val origH = 400
        val (padX, padY) = FaceDetectionHardening.computePaddingPx(origW, origH, fraction = 0.15f)
        assertEquals(90, padX)
        assertEquals(60, padY)

        val paddedW = origW + 2 * padX
        val paddedH = origH + 2 * padY

        // Suppose a face sits in canonical [0.25..0.75] x [0.20..0.80] in the original image.
        val canonicalFace = DetectedFace.syntheticTestFace(
            centerX = 0.50f,
            centerY = 0.50f,
            faceWidth = 0.50f,
            faceHeight = 0.60f,
        )

        // Map canonical landmarks into padded normalized space
        fun toPadded(pt: NormalizedPoint): NormalizedPoint = NormalizedPoint(
            x = (pt.x * origW + padX) / paddedW.toFloat(),
            y = (pt.y * origH + padY) / paddedH.toFloat(),
        )

        val origMin = minOf(origW, origH).toFloat()
        val paddedMin = minOf(paddedW, paddedH).toFloat()
        val paddedFace = canonicalFace.copy(
            boundsLeft = (canonicalFace.boundsLeft * origW + padX) / paddedW.toFloat(),
            boundsTop = (canonicalFace.boundsTop * origH + padY) / paddedH.toFloat(),
            boundsRight = (canonicalFace.boundsRight * origW + padX) / paddedW.toFloat(),
            boundsBottom = (canonicalFace.boundsBottom * origH + padY) / paddedH.toFloat(),
            leftEyeCenter = toPadded(canonicalFace.leftEyeCenter),
            leftEyeRadius = canonicalFace.leftEyeRadius * (origMin / paddedMin),
            rightEyeCenter = toPadded(canonicalFace.rightEyeCenter),
            rightEyeRadius = canonicalFace.rightEyeRadius * (origMin / paddedMin),
            noseBridge = toPadded(canonicalFace.noseBridge),
            noseTip = toPadded(canonicalFace.noseTip),
            noseLeftWing = toPadded(canonicalFace.noseLeftWing),
            noseRightWing = toPadded(canonicalFace.noseRightWing),
            mouthCenter = toPadded(canonicalFace.mouthCenter),
            mouthLeftCorner = toPadded(canonicalFace.mouthLeftCorner),
            mouthRightCorner = toPadded(canonicalFace.mouthRightCorner),
            mouthUpperLip = toPadded(canonicalFace.mouthUpperLip),
            mouthLowerLip = toPadded(canonicalFace.mouthLowerLip),
            leftJawContour = canonicalFace.leftJawContour.map(::toPadded),
            rightJawContour = canonicalFace.rightJawContour.map(::toPadded),
            chinTip = toPadded(canonicalFace.chinTip),
            faceOvalContour = canonicalFace.faceOvalContour.map(::toPadded),
        )

        val restored = FaceDetectionHardening.unmapPaddedFace(paddedFace, origW, origH, padX, padY)
        assertEquals(canonicalFace.boundsLeft, restored.boundsLeft, 1e-4f)
        assertEquals(canonicalFace.boundsTop, restored.boundsTop, 1e-4f)
        assertEquals(canonicalFace.boundsRight, restored.boundsRight, 1e-4f)
        assertEquals(canonicalFace.boundsBottom, restored.boundsBottom, 1e-4f)
        assertEquals(canonicalFace.leftEyeCenter.x, restored.leftEyeCenter.x, 1e-4f)
        assertEquals(canonicalFace.leftEyeCenter.y, restored.leftEyeCenter.y, 1e-4f)
        assertEquals(canonicalFace.leftEyeRadius, restored.leftEyeRadius, 1e-4f)
        assertEquals(canonicalFace.noseTip.x, restored.noseTip.x, 1e-4f)
        assertEquals(canonicalFace.chinTip.y, restored.chinTip.y, 1e-4f)
        assertEquals(canonicalFace.faceOvalContour.size, restored.faceOvalContour.size)
        for (i in canonicalFace.faceOvalContour.indices) {
            assertEquals(canonicalFace.faceOvalContour[i].x, restored.faceOvalContour[i].x, 1e-4f)
            assertEquals(canonicalFace.faceOvalContour[i].y, restored.faceOvalContour[i].y, 1e-4f)
        }
    }

    @Test
    fun darkPortraitGammaLiftBoostsLowLumaCopyWithoutMutatingSource() {
        val darkSource = IntArray(64) { i ->
            val v = 12 + (i % 10)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val snapshot = darkSource.copyOf()

        val (lifted, didBoost) = FaceDetectionHardening.applyGammaLiftIfDark(darkSource)
        assertTrue(didBoost)
        assertNotSame(darkSource, lifted)
        assertArrayEquals(snapshot, darkSource) // Source array must never be mutated

        val liftedLuma = FaceDetectionHardening.computeSampledMedianLuminance(lifted)
        val originalLuma = FaceDetectionHardening.computeSampledMedianLuminance(darkSource)
        assertTrue("Expected boosted luma > original luma ($liftedLuma vs $originalLuma)", liftedLuma > originalLuma * 2f)

        // Normal-exposure image is returned untouched without allocation
        val brightSource = IntArray(64) { 0xFF909090.toInt() }
        val (sameArray, didBoostBright) = FaceDetectionHardening.applyGammaLiftIfDark(brightSource)
        assertFalse(didBoostBright)
        assertSame(brightSource, sameArray)
    }

    @Test
    fun multiPassFallbackRetriesPaddingAndFallsBackFromGpuSilentZeroToCpu() {
        val face = DetectedFace.syntheticTestFace()

        // 1. Pass 1 succeeds -> no padding retry, no CPU fallback
        var pass2Called = false
        var cpuCalled = false
        val p1Outcome = FaceDetectionHardening.runMultiPassFallback(
            isGpuActive = true,
            runPass1Primary = { listOf(face) },
            runPass2PaddedPrimary = {
                pass2Called = true
                emptyList()
            },
            runCpuFallback = {
                cpuCalled = true
                null
            },
        )
        assertEquals(1, p1Outcome.faces.size)
        assertFalse(p1Outcome.usedPaddedBorder)
        assertFalse(p1Outcome.switchedToCpu)
        assertFalse(pass2Called)
        assertFalse(cpuCalled)

        // 2. Pass 1 empty -> Pass 2 padded succeeds
        cpuCalled = false
        val p2Outcome = FaceDetectionHardening.runMultiPassFallback(
            isGpuActive = true,
            runPass1Primary = { emptyList() },
            runPass2PaddedPrimary = { listOf(face) },
            runCpuFallback = {
                cpuCalled = true
                null
            },
        )
        assertEquals(1, p2Outcome.faces.size)
        assertTrue(p2Outcome.usedPaddedBorder)
        assertFalse(p2Outcome.switchedToCpu)
        assertFalse(cpuCalled)

        // 3. GPU Pass 1 & Pass 2 silently return 0 faces -> CPU XNNPACK fallback recovers face
        val gpuFallbackOutcome = FaceDetectionHardening.runMultiPassFallback(
            isGpuActive = true,
            runPass1Primary = { emptyList() },
            runPass2PaddedPrimary = { emptyList() },
            runCpuFallback = { listOf(face) to false },
        )
        assertEquals(1, gpuFallbackOutcome.faces.size)
        assertTrue(gpuFallbackOutcome.switchedToCpu)
        assertFalse(gpuFallbackOutcome.usedPaddedBorder)
    }
}
