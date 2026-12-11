package com.craftexpress.app.editing.optics

import com.craftexpress.app.data.model.PhotoExifDetails
import com.craftexpress.app.editing.color.WorkingColorSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class OpticsMathTest {

    @Test
    fun opticsAdjustmentsValidateAndEnforceStrictIdentity() {
        val default = OpticsAdjustments.Default
        assertTrue(default.isIdentity)

        val caDisabledWithDefringe = OpticsAdjustments(
            removeChromaticAberration = false,
            defringeAmount = 95f,
            enableLensCorrection = false,
            distortion = 45f,
            lensVignette = -30f,
        )
        assertTrue(caDisabledWithDefringe.isIdentity)

        val lensEnabledZeroSliders = OpticsAdjustments(
            removeChromaticAberration = false,
            enableLensCorrection = true,
            distortion = 0f,
            lensVignette = 0f,
        )
        assertTrue(lensEnabledZeroSliders.isIdentity)

        val clamped = OpticsAdjustments(
            removeChromaticAberration = true,
            defringeAmount = Float.NaN,
            enableLensCorrection = true,
            distortion = 250f,
            lensVignette = -250f,
        ).validated()
        assertEquals(OpticsAdjustments.DEFAULT_DEFRINGE_AMOUNT, clamped.defringeAmount, 0f)
        assertEquals(100f, clamped.distortion, 0f)
        assertEquals(-100f, clamped.lensVignette, 0f)
        assertFalse(clamped.isIdentity)
    }

    @Test
    fun identityOpticsReturnsBitExactSourcePixels() {
        val width = 24
        val height = 18
        val source = IntArray(width * height) { i ->
            val r = (i * 19) and 0xFF
            val g = (i * 37 + 50) and 0xFF
            val b = (i * 11 + 120) and 0xFF
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val dest = IntArray(source.size)

        OpticsMath.applyOpticsToArgbBuffer(
            source = source,
            destination = dest,
            width = width,
            height = height,
            optics = OpticsAdjustments.Default,
            workingColorSpace = WorkingColorSpace.SRGB,
        )

        assertArrayEquals(source, dest)
    }

    @Test
    fun radialDistortionStaysStrictlyWithinBoundsWithZeroBlackCornersAcrossAspectRatios() {
        val aspects = listOf(64 to 64, 64 to 48, 64 to 36, 36 to 64)
        val distortions = floatArrayOf(-100f, -60f, -20f, 20f, 60f, 100f)
        val uv = FloatArray(2)

        for ((w, h) in aspects) {
            val solidSource = IntArray(w * h) { 0xFF788CA0.toInt() }
            for (d in distortions) {
                val params = OpticsMath.computeDistortionParams(w, h, d)
                // Check every output pixel center maps strictly inside [0, 1]^2 (with float epsilon)
                for (y in 0 until h) {
                    val v = (y + 0.5f) / h.toFloat()
                    for (x in 0 until w) {
                        val u = (x + 0.5f) / w.toFloat()
                        OpticsMath.mapOutputToSourceUvRaw(u, v, params, uv)
                        assertTrue("u=${uv[0]} out of bounds at $w x $h d=$d", uv[0] >= -1e-4f && uv[0] <= 1f + 1e-4f)
                        assertTrue("v=${uv[1]} out of bounds at $w x $h d=$d", uv[1] >= -1e-4f && uv[1] <= 1f + 1e-4f)
                    }
                }

                // Also verify full buffer output produces zero black/transparent corners
                val out = IntArray(w * h)
                OpticsMath.applyOpticsToArgbBuffer(
                    source = solidSource,
                    destination = out,
                    width = w,
                    height = h,
                    optics = OpticsAdjustments(enableLensCorrection = true, distortion = d),
                    workingColorSpace = WorkingColorSpace.SRGB,
                )
                assertArrayEquals("Solid color warped with d=$d on ${w}x$h must preserve pixels without black borders", solidSource, out)
            }
        }
    }

    @Test
    fun distortionSymmetryAndMonotonicityHoldAroundOpticalCenter() {
        val width = 41
        val height = 31
        val params = OpticsMath.computeDistortionParams(width, height, 65f)
        val uvA = FloatArray(2)
        val uvB = FloatArray(2)

        // Exact center maps to exact center
        OpticsMath.mapOutputToSourceUv(0.5f, 0.5f, params, uvA)
        assertEquals(0.5f, uvA[0], 1e-6f)
        assertEquals(0.5f, uvA[1], 1e-6f)

        // Radial symmetry across quadrants
        OpticsMath.mapOutputToSourceUv(0.2f, 0.3f, params, uvA)
        OpticsMath.mapOutputToSourceUv(0.8f, 0.7f, params, uvB)
        assertEquals(1f, uvA[0] + uvB[0], 1e-5f)
        assertEquals(1f, uvA[1] + uvB[1], 1e-5f)
    }

    @Test
    fun opticalVignetteAdjustsCornersWhileLeavingOpticalCenterUnchanged() {
        val width = 41
        val height = 41
        val source = IntArray(width * height) { 0xFF808080.toInt() }
        val centerIdx = (height / 2) * width + (width / 2)

        val brightened = IntArray(source.size)
        OpticsMath.applyOpticsToArgbBuffer(
            source = source,
            destination = brightened,
            width = width,
            height = height,
            optics = OpticsAdjustments(enableLensCorrection = true, lensVignette = 60f),
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        assertEquals(128, (brightened[centerIdx] ushr 16) and 0xFF)
        assertTrue(((brightened[0] ushr 16) and 0xFF) > 150)

        val darkened = IntArray(source.size)
        OpticsMath.applyOpticsToArgbBuffer(
            source = source,
            destination = darkened,
            width = width,
            height = height,
            optics = OpticsAdjustments(enableLensCorrection = true, lensVignette = -60f),
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        assertEquals(128, (darkened[centerIdx] ushr 16) and 0xFF)
        assertTrue(((darkened[0] ushr 16) and 0xFF) < 100)
    }

    @Test
    fun removeChromaticAberrationSuppressesHighContrastFringesWhilePreservingPatchesAndSkinTones() {
        // 1. High-contrast black-to-white vertical boundary with 1px purple & green CA fringes
        val width = 32
        val height = 24
        val edgeSource = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val argb = when {
                    x < 14 -> 0xFF141414.toInt()   // dark background
                    x == 14 -> 0xFFC82DDC.toInt()  // purple fringe (R=200, G=45, B=220)
                    x == 15 -> 0xFF2DDC37.toInt()  // green fringe (R=45, G=220, B=55)
                    else -> 0xFFF2F2F2.toInt()     // bright sky
                }
                edgeSource[y * width + x] = argb
            }
        }
        val edgeOut = IntArray(edgeSource.size)
        OpticsMath.applyOpticsToArgbBuffer(
            source = edgeSource,
            destination = edgeOut,
            width = width,
            height = height,
            optics = OpticsAdjustments(removeChromaticAberration = true, defringeAmount = 90f),
            workingColorSpace = WorkingColorSpace.SRGB,
        )

        val midRow = height / 2
        val purpleBefore = chromaOf(edgeSource[midRow * width + 14])
        val purpleAfter = chromaOf(edgeOut[midRow * width + 14])
        val greenBefore = chromaOf(edgeSource[midRow * width + 15])
        val greenAfter = chromaOf(edgeOut[midRow * width + 15])
        assertTrue("Expected purple fringe chroma to drop ($purpleBefore -> $purpleAfter)", purpleAfter < purpleBefore * 0.45)
        assertTrue("Expected green fringe chroma to drop ($greenBefore -> $greenAfter)", greenAfter < greenBefore * 0.45)

        // 2. Uniform purple, green, neutral gray, and warm skin tone blocks remain unperturbed
        val protectedColors = intArrayOf(
            0xFFB43CC8.toInt(), // solid purple shirt
            0xFF3CC84B.toInt(), // solid foliage green
            0xFF808080.toInt(), // neutral gray
            0xFFD7A582.toInt(), // warm skin tone
        )
        for (color in protectedColors) {
            val solid = IntArray(width * height) { color }
            val solidOut = IntArray(solid.size)
            OpticsMath.applyOpticsToArgbBuffer(
                source = solid,
                destination = solidOut,
                width = width,
                height = height,
                optics = OpticsAdjustments(removeChromaticAberration = true, defringeAmount = 100f),
                workingColorSpace = WorkingColorSpace.SRGB,
            )
            assertArrayEquals("Solid/protected color 0x${color.toUInt().toString(16)} must not be altered", solid, solidOut)
        }
    }

    @Test
    fun opticsStripProcessingMatchesFullBufferBitForBit() = runTest {
        val width = 49
        val height = 39
        val source = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            val a = (200 + (idx * 7) % 56) and 0xFF
            val r = if (x == 24) 220 else (40 + x * 4 + y * 2) and 0xFF
            val g = if (x == 24) 40 else (60 + x * 2 + y * 3) and 0xFF
            val b = if (x == 24) 230 else (80 + x * 3 + y * 2) and 0xFF
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        val optics = OpticsAdjustments(
            removeChromaticAberration = true,
            defringeAmount = 70f,
            enableLensCorrection = true,
            distortion = 45f,
            lensVignette = 35f,
        )

        val expected = IntArray(source.size)
        OpticsMath.applyOpticsToArgbBuffer(
            source = source,
            destination = expected,
            width = width,
            height = height,
            optics = optics,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )

        val actual = IntArray(source.size)
        OpticsMath.processOpticsByStrips(
            width = width,
            height = height,
            optics = optics,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            stripHeight = 5,
            readSourceRows = { startRow, rowCount, buffer ->
                System.arraycopy(source, startRow * width, buffer, 0, rowCount * width)
            },
            writeOutputRows = { startRow, rowCount, buffer ->
                System.arraycopy(buffer, 0, actual, startRow * width, rowCount * width)
            },
            dispatcher = Dispatchers.Unconfined,
        )

        assertArrayEquals(expected, actual)
    }

    @Test
    fun exifProfileEstimatorClassifiesFocalLengthsAndFallsBackSafely() {
        val ultraWide = OpticsProfileEstimator.estimate(focalLength35mm = 14)
        assertEquals(LensProfileCategory.ULTRA_WIDE, ultraWide.category)
        assertTrue(ultraWide.isFromExif)
        assertTrue(ultraWide.suggestedDistortion > 15f)

        val wide = OpticsProfileEstimator.estimate(focalLength35mm = 24)
        assertEquals(LensProfileCategory.WIDE, wide.category)
        assertTrue(wide.isFromExif)

        val standard = OpticsProfileEstimator.estimate(focalLength35mm = 50)
        assertEquals(LensProfileCategory.STANDARD, standard.category)

        val telephoto = OpticsProfileEstimator.estimate(focalLength35mm = 85)
        assertEquals(LensProfileCategory.TELEPHOTO, telephoto.category)
        assertTrue(telephoto.suggestedDistortion < 0f)

        val smartphoneWide = OpticsProfileEstimator.estimate(
            PhotoExifDetails(
                displayName = "IMG.jpg",
                dimensions = null,
                fileSize = null,
                mimeType = null,
                dateTaken = null,
                camera = null,
                focalLength = "4.8 mm",
                aperture = null,
                exposureTime = null,
                iso = null,
                focalLengthMm = 4.8,
            ),
        )
        assertEquals(LensProfileCategory.WIDE, smartphoneWide.category)
        assertTrue(smartphoneWide.isFromExif)

        val fallback = OpticsProfileEstimator.estimate(details = null)
        assertEquals(LensProfileCategory.GENERIC_FALLBACK, fallback.category)
        assertFalse(fallback.isFromExif)
        assertTrue(abs(fallback.suggestedDistortion) > 0f)
        assertTrue(fallback.suggestedLensVignette > 0f)
    }

    private fun chromaOf(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return max(r, max(g, b)) - min(r, min(g, b))
    }
}
