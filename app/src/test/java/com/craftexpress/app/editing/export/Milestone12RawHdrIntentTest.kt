package com.craftexpress.app.editing.export

import com.craftexpress.app.data.ExternalImageRequest
import com.craftexpress.app.data.ExternalIntentImporter
import com.craftexpress.app.data.ExternalLaunchMode
import com.craftexpress.app.editing.color.DynamicRangeType
import com.craftexpress.app.editing.color.MediaFormatDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Milestone12RawHdrIntentTest {

    @Test
    fun mediaFormatDetectorRecognizesDngByExtensionAndMimeWithOctetStreamFallback() {
        assertTrue(MediaFormatDetector.isDngSource(mimeType = "image/x-adobe-dng"))
        assertTrue(MediaFormatDetector.isDngSource(mimeType = "application/octet-stream", displayName = "IMG_001.DNG"))
        assertTrue(MediaFormatDetector.isDngSource(uriString = "content://media/external/file/RAW_42.dng?foo=1"))
        assertFalse(MediaFormatDetector.isDngSource(mimeType = "image/jpeg", displayName = "IMG_001.jpg"))

        assertTrue(
            MediaFormatDetector.isSupportedImageSource(
                mimeType = "application/octet-stream",
                displayName = "sample.dng",
            ),
        )
        assertEquals(
            "image/x-adobe-dng",
            MediaFormatDetector.normalizeMimeType(
                mimeType = "application/octet-stream",
                displayName = "sample.dng",
            ),
        )
    }

    @Test
    fun mediaFormatDetectorDetectsUltraHdrXmpHeaderWithinBoundedBytes() {
        val hdrXmp = """<?xpacket begin=""?><x:xmpmeta><rdf:Description hdrgm:Version="1.0" hdrgm:GainMapMax="2.5"/></rdf:Description>""".toByteArray()
        assertTrue(MediaFormatDetector.containsGainmapXmpHeader(hdrXmp))

        val sdrHeader = """Exif..Canon EOS R5..Adobe Photoshop Lightroom""".toByteArray()
        assertFalse(MediaFormatDetector.containsGainmapXmpHeader(sdrHeader))
    }

    @Test
    fun dynamicRangeTypeRoundTripsSafelyFromStorageName() {
        assertEquals(DynamicRangeType.ULTRA_HDR_GAINMAP, DynamicRangeType.fromStorageName("ULTRA_HDR_GAINMAP"))
        assertEquals(DynamicRangeType.HDR_10BIT, DynamicRangeType.fromStorageName("HDR_10BIT"))
        assertEquals(DynamicRangeType.SDR_8BIT, DynamicRangeType.fromStorageName(null))
        assertEquals(DynamicRangeType.SDR_8BIT, DynamicRangeType.fromStorageName("UNKNOWN_VALUE"))
        assertTrue(DynamicRangeType.ULTRA_HDR_GAINMAP.isHdr)
        assertTrue(DynamicRangeType.HDR_10BIT.isHdr)
        assertFalse(DynamicRangeType.SDR_8BIT.isHdr)
    }

    @Test
    fun ultraHdrExportSettingsForceJpegAndSupportHeicFileNaming() {
        val ultraHdrValidated = ExportSettings(
            format = ExportFormat.PNG,
            dynamicRange = ExportDynamicRange.ULTRA_HDR,
        ).validated()
        assertEquals(ExportFormat.JPEG, ultraHdrValidated.format)

        val heicName = ExportFileNameGenerator.generate(
            sourceDisplayName = "sunset_raw.dng",
            format = ExportFormat.JPEG,
            timestampEpochMs = 1_750_000_000_000L,
            overrideExtension = "heic",
        )
        assertTrue(heicName.endsWith(".heic"))
        assertTrue(heicName.startsWith("sunset_raw_CraftExpress_"))
    }

    @Test
    fun syntheticGainmapWeightIsZeroInShadowsAndPositiveInHighlights() {
        val shadowGain = UltraHdrGainmapProcessor.computeSyntheticGainByte(24, 24, 24)
        val midGain = UltraHdrGainmapProcessor.computeSyntheticGainByte(120, 120, 120)
        val highlightGain = UltraHdrGainmapProcessor.computeSyntheticGainByte(250, 245, 240)

        assertEquals(0, shadowGain)
        assertTrue(midGain in 0..highlightGain)
        assertTrue(highlightGain in 100..255)
    }

    @Test
    fun externalIntentRequestIdsIncreaseMonotonicallyAndPreserveLaunchMode() {
        val firstId = ExternalIntentImporter.nextRequestId()
        val secondId = ExternalIntentImporter.nextRequestId()
        assertTrue(firstId > 0L)
        assertTrue(secondId > firstId)

        val editRequest = ExternalImageRequest(
            requestId = firstId,
            sourceUriString = "content://media/external/images/media/10",
            mode = ExternalLaunchMode.EDIT,
            mimeType = "image/jpeg",
        )
        val sendRequest = ExternalImageRequest(
            requestId = secondId,
            sourceUriString = "content://media/external/images/media/11",
            mode = ExternalLaunchMode.SEND,
            mimeType = "image/png",
        )
        assertNotEquals(editRequest.mode, sendRequest.mode)
        assertEquals(ExternalLaunchMode.EDIT, editRequest.mode)
        assertEquals(ExternalLaunchMode.SEND, sendRequest.mode)
    }
}
