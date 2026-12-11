package com.craftexpress.app.editing.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportSettingsAndDimensionsTest {

    @Test
    fun formatMetadataPropertiesAreAccurate() {
        assertEquals("image/jpeg", ExportFormat.JPEG.mimeType)
        assertEquals("jpg", ExportFormat.JPEG.extension)
        assertTrue(ExportFormat.JPEG.supportsQuality)
        assertFalse(ExportFormat.JPEG.supportsAlpha)

        assertEquals("image/png", ExportFormat.PNG.mimeType)
        assertEquals("png", ExportFormat.PNG.extension)
        assertFalse(ExportFormat.PNG.supportsQuality)
        assertTrue(ExportFormat.PNG.supportsAlpha)

        assertEquals("image/webp", ExportFormat.WEBP.mimeType)
        assertEquals("webp", ExportFormat.WEBP.extension)
        assertTrue(ExportFormat.WEBP.supportsQuality)
        assertTrue(ExportFormat.WEBP.supportsAlpha)

        assertEquals("image/x-adobe-dng", ExportFormat.DNG.mimeType)
        assertEquals("dng", ExportFormat.DNG.extension)
        assertEquals("RAW (DNG)", ExportFormat.DNG.displayName)
        assertFalse(ExportFormat.DNG.supportsQuality)
        assertFalse(ExportFormat.DNG.supportsAlpha)
    }

    @Test
    fun settingsValidationClampsQualityDimensionsAndLocationPrivacy() {
        val raw = ExportSettings(
            format = ExportFormat.JPEG,
            quality = 150,
            resolution = ExportResolution.Custom(width = 12, height = 99_999),
            colorSpace = ExportColorSpace.PRESERVE_SOURCE,
            includeMetadata = false,
            includeLocationMetadata = true,
        )

        val validated = raw.validated()
        assertEquals(100, validated.quality)
        assertEquals(
            ExportResolution.Custom(
                width = ExportDimensionCalculator.MIN_DIMENSION_PX,
                height = ExportDimensionCalculator.MAX_DIMENSION_PX,
            ),
            validated.resolution,
        )
        assertFalse(validated.includeLocationMetadata)
    }

    @Test
    fun dimensionCalculatorPreservesOriginalAndAspectLockedScaling() {
        assertEquals(
            4032 to 3024,
            ExportDimensionCalculator.resolveOutputDimensions(4032, 3024, ExportResolution.Original),
        )
        assertEquals(
            2048 to 1536,
            ExportDimensionCalculator.scaleForLongEdge(4032, 3024, 2048),
        )
        // Never upscale when requested long edge exceeds original
        assertEquals(
            1200 to 900,
            ExportDimensionCalculator.scaleForLongEdge(1200, 900, 2048),
        )
        assertEquals(1500, ExportDimensionCalculator.heightForWidth(4000, 3000, 2000))
        assertEquals(2000, ExportDimensionCalculator.widthForHeight(4000, 3000, 1500))
    }

    @Test
    fun fileNameGeneratorDistinguishesExportsAndStripsPreviousSuffixes() {
        val first = ExportFileNameGenerator.generate("DSC 1042.JPG", ExportFormat.JPEG, timestampEpochMs = 1_750_000_000_000L)
        assertTrue(first.startsWith("DSC_1042_CraftExpress_"))
        assertTrue(first.endsWith(".jpg"))

        val reExport = ExportFileNameGenerator.generate(first, ExportFormat.WEBP, timestampEpochMs = 1_750_000_060_000L)
        assertTrue(reExport.startsWith("DSC_1042_CraftExpress_"))
        assertEquals(1, Regex("_CraftExpress_").findAll(reExport).count())
        assertTrue(reExport.endsWith(".webp"))
    }
}
