package com.craftexpress.app.editing.masking

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.export.StripPixelEditProcessor
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.pipeline.CpuPixelEditProcessor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskingProcessorTest {

    @Test
    fun defaultMaskingIsStrictNoOp() {
        val width = 48
        val height = 48
        val src = IntArray(width * height) { i ->
            val r = (i * 17) and 0xFF
            val g = (i * 31) and 0xFF
            val b = (i * 43) and 0xFF
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val dst = IntArray(width * height)
        val mask = SoftMaskBuffer(width, height, ByteArray(width * height) { 255.toByte() })

        MaskingProcessor.applyToArgbPixels(
            source = src,
            destination = dst,
            width = width,
            height = height,
            masking = MaskingAdjustments.Default,
            subjectMask = mask,
        )

        assertArrayEquals(src, dst)
    }

    @Test
    fun subjectVsBackgroundTargetsExclusivelySelectedHalf() {
        val width = 64
        val height = 32
        val basePixel = (0xFF shl 24) or (110 shl 16) or (110 shl 8) or 110
        val src = IntArray(width * height) { basePixel }
        // Left half = subject (255), Right half = background (0)
        val maskBytes = ByteArray(width * height) { idx ->
            val x = idx % width
            if (x < width / 2) 255.toByte() else 0
        }
        val mask = SoftMaskBuffer(width, height, maskBytes)

        val subjectDst = IntArray(width * height)
        MaskingProcessor.applyToArgbPixels(
            source = src,
            destination = subjectDst,
            width = width,
            height = height,
            masking = MaskingAdjustments(
                enabled = true,
                target = MaskTarget.SUBJECT,
                adjustments = LocalMaskAdjustments(exposure = 1.0f),
            ),
            subjectMask = mask,
        )
        // Left interior changed cleanly, right interior stays untouched
        val subLeftR = (subjectDst[16 * width + 8] ushr 16) and 0xFF
        assertTrue("Expected brighter subject pixel (> 140), got $subLeftR", subLeftR > 140)
        assertEquals(basePixel, subjectDst[16 * width + 48])

        val bgDst = IntArray(width * height)
        MaskingProcessor.applyToArgbPixels(
            source = src,
            destination = bgDst,
            width = width,
            height = height,
            masking = MaskingAdjustments(
                enabled = true,
                target = MaskTarget.BACKGROUND,
                adjustments = LocalMaskAdjustments(exposure = 1.0f),
            ),
            subjectMask = mask,
        )
        val bgRightR = (bgDst[16 * width + 48] ushr 16) and 0xFF
        assertEquals(basePixel, bgDst[16 * width + 8])
        assertTrue("Expected brighter background pixel (> 140), got $bgRightR", bgRightR > 140)
    }

    @Test
    fun luminanceRangeMaskGatesLocalAdjustmentsByLuminanceBand() {
        val width = 64
        val height = 32
        val darkPx = (0xFF shl 24) or (35 shl 16) or (35 shl 8) or 35
        val brightPx = (0xFF shl 24) or (200 shl 16) or (200 shl 8) or 200
        val src = IntArray(width * height) { idx ->
            if (idx / width < height / 2) darkPx else brightPx
        }
        val mask = SoftMaskBuffer(width, height, ByteArray(width * height) { 255.toByte() })

        val dst = IntArray(width * height)
        MaskingProcessor.applyToArgbPixels(
            source = src,
            destination = dst,
            width = width,
            height = height,
            masking = MaskingAdjustments(
                enabled = true,
                target = MaskTarget.SUBJECT,
                luminanceRange = LuminanceRangeMask(
                    enabled = true,
                    minLuma = 0.65f,
                    maxLuma = 0.95f,
                    feather = 0.05f,
                ),
                adjustments = LocalMaskAdjustments(exposure = -1.2f),
            ),
            subjectMask = mask,
        )

        // Dark top row stays unchanged while bright bottom row gets darkened
        assertEquals(darkPx, dst[2 * width + 16])
        val brightOutR = (dst[24 * width + 16] ushr 16) and 0xFF
        assertTrue("Expected bright band darkened below 165, got $brightOutR", brightOutR < 165)
    }

    @Test
    fun haloFreeBackgroundBlurDoesNotBleedHighContrastSubjectColorIntoBackground() {
        val width = 80
        val height = 40
        val src = IntArray(width * height)
        val maskBytes = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val isSubject = x in 20..39
                if (isSubject) {
                    // Neon crimson subject foreground
                    src[y * width + x] = (0xFF shl 24) or (255 shl 16) or (10 shl 8) or 10
                    maskBytes[y * width + x] = 255.toByte()
                } else {
                    // Alternating cool blue-gray background pixels
                    val blue = if (((x + y) and 1) == 0) 200 else 120
                    src[y * width + x] = (0xFF shl 24) or (40 shl 16) or (80 shl 8) or blue
                    maskBytes[y * width + x] = 0
                }
            }
        }
        val mask = SoftMaskBuffer(width, height, maskBytes)

        val dst = IntArray(width * height)
        MaskingProcessor.applyToArgbPixels(
            source = src,
            destination = dst,
            width = width,
            height = height,
            masking = MaskingAdjustments(
                enabled = true,
                target = MaskTarget.BACKGROUND,
                adjustments = LocalMaskAdjustments(blurAmount = 80f),
            ),
            subjectMask = mask,
        )

        // Check pixel right outside subject edge (x = 41): red channel must remain near 40 (no neon crimson halo bleed)
        val boundaryBgPx = dst[20 * width + 41]
        val r = (boundaryBgPx ushr 16) and 0xFF
        val b = boundaryBgPx and 0xFF
        assertTrue("Foreground red bled into background edge: r=$r", r <= 48)
        // Checkerboard background blue values (120 / 200) should average toward ~160
        assertTrue("Expected smoothed background blue around ~160, got b=$b", b in 135..185)
    }

    @Test
    fun cpuAndInPlaceStripProcessorMatchBitForBitAcrossMaskBlurAndGlobalSpatialPasses() = runTest {
        val width = 96
        val height = 96
        val source = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            val r = (70 + (x * 120) / width).coerceIn(0, 255)
            val g = (85 + (y * 100) / height).coerceIn(0, 255)
            val b = (65 + ((x + y) * 90) / (width + height)).coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val maskBytes = ByteArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            val dist = kotlin.math.hypot((x - width / 2).toDouble(), (y - height / 2).toDouble())
            ((1.0 - (dist / 36.0)).coerceIn(0.0, 1.0) * 255.0).toInt().toByte()
        }
        val mask = SoftMaskBuffer(width, height, maskBytes)

        val adjustments = EditAdjustments(
            exposure = 0.25f,
            detail = DetailAdjustments(sharpening = 35f),
            effects = EffectsAdjustments(clarity = 20f),
            masking = MaskingAdjustments(
                enabled = true,
                target = MaskTarget.BACKGROUND,
                adjustments = LocalMaskAdjustments(
                    exposure = -0.35f,
                    saturation = -25f,
                    blurAmount = 45f,
                ),
            ),
        )

        val cpuOut = IntArray(width * height)
        CpuPixelEditProcessor.processArgbBufferParallel(
            source = source,
            destination = cpuOut,
            width = width,
            height = height,
            adjustments = adjustments,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            subjectMask = mask,
        )

        // Run StripPixelEditProcessor strictly IN-PLACE on a single array to verify zero row-aliasing!
        val stripInPlace = source.copyOf()
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            adjustments = adjustments,
            stripHeight = 16,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            readStrip = { y, rows, buf ->
                System.arraycopy(stripInPlace, y * width, buf, 0, rows * width)
            },
            writeStrip = { y, rows, buf ->
                System.arraycopy(buf, 0, stripInPlace, y * width, rows * width)
            },
            subjectMask = mask,
        )

        assertArrayEquals(cpuOut, stripInPlace)
    }
}
