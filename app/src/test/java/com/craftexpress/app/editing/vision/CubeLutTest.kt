package com.craftexpress.app.editing.vision

import com.craftexpress.app.editing.model.EditAdjustments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CubeLutTest {

    private fun buildIdentityCubeText(size: Int, includeDomainAndComments: Boolean = false): String = buildString {
        appendLine("# Generated test identity LUT")
        appendLine("TITLE \"Identity $size\"")
        appendLine("LUT_3D_SIZE $size")
        if (includeDomainAndComments) {
            appendLine("DOMAIN_MIN 0.0 0.0 0.0")
            appendLine("DOMAIN_MAX 1.0 1.0 1.0")
        }
        val inv = 1f / (size - 1).toFloat()
        for (b in 0 until size) {
            for (g in 0 until size) {
                for (r in 0 until size) {
                    appendLine(String.format(Locale.US, "%.6f %.6f %.6f", r * inv, g * inv, b * inv))
                }
            }
        }
    }

    @Test
    fun parses17And33CubeFilesAndEvaluatesIdentityTrilinearExactly() {
        val lut17 = CubeLutParser.parse(buildIdentityCubeText(17, includeDomainAndComments = true))
        assertEquals("Identity 17", lut17.title)
        assertEquals(17, lut17.size)
        assertEquals(17 * 17 * 17 * 3, lut17.data.size)

        val lut33 = CubeLutParser.parse(buildIdentityCubeText(33))
        assertEquals(33, lut33.size)

        val out = FloatArray(3)
        val samples = floatArrayOf(0f, 0.13f, 0.37f, 0.5f, 0.78f, 1f)
        for (r in samples) {
            for (g in samples) {
                for (b in samples) {
                    lut17.sampleTrilinear(r, g, b, strength = 1f, outRgb = out)
                    assertEquals(r, out[0], 1e-4f)
                    assertEquals(g, out[1], 1e-4f)
                    assertEquals(b, out[2], 1e-4f)
                }
            }
        }
    }

    @Test
    fun trilinearInterpolationAndStrengthBlendingWorkAccurately() {
        // 2x2x2 cube that swaps R and B channels completely
        val swapCube = """
            TITLE "SwapRB"
            LUT_3D_SIZE 2
            0.0 0.0 0.0
            0.0 0.0 1.0
            0.0 1.0 0.0
            0.0 1.0 1.0
            1.0 0.0 0.0
            1.0 0.0 1.0
            1.0 1.0 0.0
            1.0 1.0 1.0
        """.trimIndent()
        val lut = CubeLutParser.parse(swapCube)
        val out = FloatArray(3)
        lut.sampleTrilinear(0.8f, 0.4f, 0.2f, strength = 1f, outRgb = out)
        assertEquals(0.2f, out[0], 1e-5f)
        assertEquals(0.4f, out[1], 1e-5f)
        assertEquals(0.8f, out[2], 1e-5f)

        // 50% strength blends linearly between input and LUT output
        lut.sampleTrilinear(0.8f, 0.4f, 0.2f, strength = 0.5f, outRgb = out)
        assertEquals(0.5f, out[0], 1e-5f)
        assertEquals(0.4f, out[1], 1e-5f)
        assertEquals(0.5f, out[2], 1e-5f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun malformedCubeFileThrowsCleanly() {
        CubeLutParser.parse(
            """
            LUT_3D_SIZE 4
            0.0 0.0 0.0
            0.1 0.2 0.3
            """.trimIndent(),
        )
    }

    @Test
    fun cubeLutCacheEnforcesBoundedLruEvictionAndClear() {
        val lut = CubeLutParser.parse(buildIdentityCubeText(2))
        val cache = CubeLutCache(maxEntries = 2)
        cache.put("a", lut)
        cache.put("b", lut)
        assertNotNull(cache.get("a")) // touches 'a', making 'b' eldest
        cache.put("c", lut)

        assertEquals(2, cache.size)
        assertNotNull(cache.get("a"))
        assertNull(cache.get("b"))
        assertNotNull(cache.get("c"))

        cache.clear()
        assertEquals(0, cache.size)
    }

    @Test
    fun exporterProducesValid33CubeRoundTripWithVisionLook() {
        val adj = EditAdjustments.Default
            .copy(exposure = 0.35f, saturation = 12f)
            .withVision(
                HarmonixVisionAdjustments(
                    toneMapper = VisionToneMapper.AGX_NEUTRAL,
                    lookProfile = VisionLookProfile.CINE_WARM,
                    lookStrength = 75f,
                ),
            )
        val exportedText = CubeLutExporter.exportToString(
            adjustments = adj,
            title = "Warm Export",
            size = 17,
        )
        val reparsed = CubeLutParser.parse(exportedText)
        assertEquals("Warm Export", reparsed.title)
        assertEquals(17, reparsed.size)
        val midOut = FloatArray(3)
        reparsed.sampleTrilinear(0.5f, 0.5f, 0.5f, strength = 1f, outRgb = midOut)
        assertTrue(midOut[0] > midOut[2])
    }
}
