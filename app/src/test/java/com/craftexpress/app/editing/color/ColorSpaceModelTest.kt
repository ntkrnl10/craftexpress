package com.craftexpress.app.editing.color

import com.craftexpress.app.editing.export.ExportColorSpace
import com.craftexpress.app.editing.export.ExportFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorSpaceModelTest {

    @Test
    fun classifiesStandardAndIccLikeRgbPrimariesAccurately() {
        assertEquals(
            SourceColorSpace.SRGB,
            ColorSpacePolicy.classifyRgbPrimaries(
                rx = 0.640f, ry = 0.330f,
                gx = 0.300f, gy = 0.600f,
                bx = 0.150f, by = 0.060f,
                wx = 0.3127f, wy = 0.3290f,
                isWideGamut = false,
            ),
        )

        // Real ICC profiles often carry tiny rounding differences in chromaticity coordinates.
        assertEquals(
            SourceColorSpace.DISPLAY_P3,
            ColorSpacePolicy.classifyRgbPrimaries(
                rx = 0.681f, ry = 0.319f,
                gx = 0.264f, gy = 0.691f,
                bx = 0.151f, by = 0.059f,
                wx = 0.3128f, wy = 0.3291f,
                isWideGamut = true,
            ),
        )

        assertEquals(
            SourceColorSpace.ADOBE_RGB,
            ColorSpacePolicy.classifyRgbPrimaries(
                rx = 0.640f, ry = 0.330f,
                gx = 0.210f, gy = 0.710f,
                bx = 0.150f, by = 0.060f,
                wx = 0.3127f, wy = 0.3290f,
                isWideGamut = true,
            ),
        )

        assertEquals(
            SourceColorSpace.BT_2020,
            ColorSpacePolicy.classifyRgbPrimaries(
                rx = 0.708f, ry = 0.292f,
                gx = 0.170f, gy = 0.797f,
                bx = 0.131f, by = 0.046f,
                wx = 0.3127f, wy = 0.3290f,
                isWideGamut = true,
            ),
        )
    }

    @Test
    fun handlesUnrecognizedWideGamutNonFiniteAndUnknownSafely() {
        // ProPhoto RGB uses D50 white point (~0.3457, 0.3585) -> classified as OTHER_WIDE_GAMUT
        assertEquals(
            SourceColorSpace.OTHER_WIDE_GAMUT,
            ColorSpacePolicy.classifyRgbPrimaries(
                rx = 0.7347f, ry = 0.2653f,
                gx = 0.1596f, gy = 0.8404f,
                bx = 0.0366f, by = 0.0001f,
                wx = 0.3457f, wy = 0.3585f,
                isWideGamut = true,
            ),
        )

        assertEquals(
            SourceColorSpace.UNKNOWN,
            ColorSpacePolicy.classifyRgbPrimaries(
                rx = Float.NaN, ry = 0.33f,
                gx = 0.30f, gy = 0.60f,
                bx = 0.15f, by = 0.06f,
                wx = 0.3127f, wy = 0.3290f,
                isWideGamut = true,
            ),
        )

        assertEquals(
            SourceColorSpace.UNKNOWN,
            ColorSpacePolicy.classifyRgbPrimaries(
                rx = 0.55f, ry = 0.33f,
                gx = 0.30f, gy = 0.55f,
                bx = 0.16f, by = 0.08f,
                wx = 0.3127f, wy = 0.3290f,
                isWideGamut = false,
            ),
        )
    }

    @Test
    fun exportPolicyNeverSilentlyRelabelsAndFlagsRealConversions() {
        val preserveP3 = ColorSpacePolicy.resolveExportColorDecision(
            source = SourceColorSpace.DISPLAY_P3,
            requested = ExportColorSpace.PRESERVE_SOURCE,
            format = ExportFormat.JPEG,
            apiLevel = 34,
        )
        assertEquals(WorkingColorSpace.DISPLAY_P3, preserveP3.targetWorkingColorSpace)
        assertFalse(preserveP3.requiresColorConversion)
        assertFalse(preserveP3.hasWebpLegacyIccCaveat)

        // Adobe RGB must convert colorimetrically into Display P3 working space, not silently relabel
        val preserveAdobe = ColorSpacePolicy.resolveExportColorDecision(
            source = SourceColorSpace.ADOBE_RGB,
            requested = ExportColorSpace.PRESERVE_SOURCE,
            format = ExportFormat.PNG,
            apiLevel = 34,
        )
        assertEquals(WorkingColorSpace.DISPLAY_P3, preserveAdobe.targetWorkingColorSpace)
        assertTrue(preserveAdobe.requiresColorConversion)

        val p3ToSrgb = ColorSpacePolicy.resolveExportColorDecision(
            source = SourceColorSpace.DISPLAY_P3,
            requested = ExportColorSpace.SRGB,
            format = ExportFormat.JPEG,
            apiLevel = 34,
        )
        assertEquals(WorkingColorSpace.SRGB, p3ToSrgb.targetWorkingColorSpace)
        assertTrue(p3ToSrgb.requiresColorConversion)

        val legacyWebpP3 = ColorSpacePolicy.resolveExportColorDecision(
            source = SourceColorSpace.DISPLAY_P3,
            requested = ExportColorSpace.PRESERVE_SOURCE,
            format = ExportFormat.WEBP,
            apiLevel = 28,
        )
        assertTrue(legacyWebpP3.hasWebpLegacyIccCaveat)

        val api30WebpP3 = ColorSpacePolicy.resolveExportColorDecision(
            source = SourceColorSpace.DISPLAY_P3,
            requested = ExportColorSpace.PRESERVE_SOURCE,
            format = ExportFormat.WEBP,
            apiLevel = 30,
        )
        assertFalse(api30WebpP3.hasWebpLegacyIccCaveat)
    }

    @Test
    fun exifColorSpaceTagMatchesWorkingSpace() {
        assertEquals("1", ColorSpacePolicy.exifColorSpaceTagValue(WorkingColorSpace.SRGB))
        assertEquals("65535", ColorSpacePolicy.exifColorSpaceTagValue(WorkingColorSpace.DISPLAY_P3))
    }

    @Test
    fun linearColorMatricesPreserveNeutralsAndRoundTripCleanly() {
        val out = FloatArray(3)
        ColorSpacePolicy.convertLinearSrgbToDisplayP3(0.45f, 0.45f, 0.45f, out)
        assertEquals(0.45f, out[0], 1e-4f)
        assertEquals(0.45f, out[1], 1e-4f)
        assertEquals(0.45f, out[2], 1e-4f)

        val back = FloatArray(3)
        ColorSpacePolicy.convertLinearSrgbToDisplayP3(0.75f, 0.25f, 0.15f, out)
        ColorSpacePolicy.convertLinearDisplayP3ToSrgb(out[0], out[1], out[2], back)
        assertEquals(0.75f, back[0], 1e-4f)
        assertEquals(0.25f, back[1], 1e-4f)
        assertEquals(0.15f, back[2], 1e-4f)

        // Pure green in Adobe RGB has higher cyan/green reach -> shifts red negatively or reduces red vs P3
        ColorSpacePolicy.convertLinearAdobeRgbToDisplayP3(0.5f, 0.5f, 0.5f, out)
        assertEquals(0.5f, out[0], 1e-4f)
        assertEquals(0.5f, out[1], 1e-4f)
        assertEquals(0.5f, out[2], 1e-4f)

        ColorSpacePolicy.convertLinearBt2020ToDisplayP3(0.5f, 0.5f, 0.5f, out)
        assertEquals(0.5f, out[0], 1e-4f)
        assertEquals(0.5f, out[1], 1e-4f)
        assertEquals(0.5f, out[2], 1e-4f)
    }
}
