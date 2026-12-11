package com.craftexpress.app.editing.face

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.export.StripPixelEditProcessor
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.pipeline.CpuPixelEditProcessor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil
import kotlin.math.floor

class FaceReshapeProcessorTest {

    private fun buildTexturedPortraitPixels(width: Int, height: Int): IntArray {
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val r = ((x * 5 + y * 3) and 0xFF).coerceIn(40, 230)
                val g = ((x * 2 + y * 7) and 0xFF).coerceIn(30, 210)
                val b = (((x xor y) * 9) and 0xFF).coerceIn(20, 200)
                pixels[y * width + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return pixels
    }

    @Test
    fun zeroSlidersProduceBitExactIdentityAndValidatedClampsOutOfRange() {
        val w = 96
        val h = 96
        val src = buildTexturedPortraitPixels(w, h)
        val dst = IntArray(w * h)
        val face = DetectedFace.syntheticTestFace()

        FaceReshapeProcessor.applyToArgbPixels(
            source = src,
            destination = dst,
            width = w,
            height = h,
            faceReshape = FaceReshapeAdjustments.Default,
            face = face,
        )
        assertArrayEquals(src, dst)

        val sanitized = FaceReshapeAdjustments(
            eyeSize = 250f,
            noseSlim = Float.NaN,
            jawSlim = -180f,
            lipFullness = Float.POSITIVE_INFINITY,
            faceIndex = -3,
        ).validated()
        assertEquals(100f, sanitized.eyeSize, 0f)
        assertEquals(0f, sanitized.noseSlim, 0f)
        assertEquals(-100f, sanitized.jawSlim, 0f)
        assertEquals(0f, sanitized.lipFullness, 0f)
        assertEquals(0, sanitized.faceIndex)
    }

    @Test
    fun eachFaceWarpModifiesOnlyInteriorFaceBoxWhileOutsideRemainsBitExact() {
        val w = 128
        val h = 128
        val src = buildTexturedPortraitPixels(w, h)
        val face = DetectedFace.syntheticTestFace()

        val maxX = (w - 1).toFloat()
        val maxY = (h - 1).toFloat()
        val padX = (face.boundsRight - face.boundsLeft) * maxX * 0.16f
        val padY = (face.boundsBottom - face.boundsTop) * maxY * 0.14f
        val roiMinX = floor(face.boundsLeft * maxX - padX).toInt().coerceIn(0, w - 1)
        val roiMaxX = ceil(face.boundsRight * maxX + padX).toInt().coerceIn(0, w - 1)
        val roiMinY = floor(face.boundsTop * maxY - padY).toInt().coerceIn(0, h - 1)
        val roiMaxY = ceil(face.boundsBottom * maxY + padY).toInt().coerceIn(0, h - 1)

        val configs = listOf(
            FaceReshapeAdjustments(eyeSize = 80f),
            FaceReshapeAdjustments(noseSlim = 80f),
            FaceReshapeAdjustments(jawSlim = 80f),
            FaceReshapeAdjustments(lipFullness = 80f),
        )

        for (cfg in configs) {
            val dst = IntArray(w * h)
            FaceReshapeProcessor.applyToArgbPixels(src, dst, w, h, cfg, face)

            var changedInside = 0
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val idx = y * w + x
                    val insideBox = x in roiMinX..roiMaxX && y in roiMinY..roiMaxY
                    if (!insideBox) {
                        assertEquals("Pixel outside face ROI must remain bit-exact at ($x,$y) for $cfg", src[idx], dst[idx])
                    } else if (src[idx] != dst[idx]) {
                        changedInside++
                    }
                }
            }
            assertTrue("Expected warp $cfg to modify interior pixels, changed=$changedInside", changedInside > 20)
        }
    }

    @Test
    fun rasterizeFaceSkinMaskCoversOvalCheeksAndAttenuatesEyesAndBackground() {
        val face = DetectedFace.syntheticTestFace()
        val mask = face.rasterizeFaceSkinMask(96, 96)

        val cheekAlpha = mask.sampleBilinear(0.42f, 0.50f)
        val leftEyeAlpha = mask.sampleBilinear(face.leftEyeCenter.x, face.leftEyeCenter.y)
        val cornerAlpha = mask.alphaAt(1, 1)

        assertTrue("Cheek skin alpha should be high, got $cheekAlpha", cheekAlpha > 0.75f)
        assertTrue("Eye region should be attenuated below cheek, eye=$leftEyeAlpha vs cheek=$cheekAlpha", leftEyeAlpha < cheekAlpha * 0.5f)
        assertEquals("Outside face corner must be 0", 0f, cornerAlpha, 0.01f)
    }

    @Test
    fun cpuBufferAndStripExportProduceExactParityWithFaceReshapeAndTonalEdits() = runTest {
        val w = 96
        val h = 112
        val src = buildTexturedPortraitPixels(w, h)
        val face = DetectedFace.syntheticTestFace()
        val adjustments = EditAdjustments(
            exposure = 0.25f,
            contrast = 10f,
            faceReshape = FaceReshapeAdjustments(eyeSize = 45f, jawSlim = 35f),
        )

        val cpuOut = IntArray(w * h)
        CpuPixelEditProcessor.processArgbBuffer(
            source = src,
            destination = cpuOut,
            width = w,
            height = h,
            adjustments = adjustments,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            detectedFaces = listOf(face),
        )

        val stripOut = IntArray(w * h)
        StripPixelEditProcessor.processPixelsByStrips(
            width = w,
            height = h,
            adjustments = adjustments,
            stripHeight = 24,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            readStrip = { y, rows, buf ->
                System.arraycopy(src, y * w, buf, 0, rows * w)
            },
            writeStrip = { y, rows, buf ->
                System.arraycopy(buf, 0, stripOut, y * w, rows * w)
            },
            detectedFaces = listOf(face),
        )

        assertArrayEquals(cpuOut, stripOut)
        assertFalse(cpuOut.contentEquals(src))
    }
}
