package com.craftexpress.app.editing.frame

import com.craftexpress.app.data.model.PhotoExifDetails
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.model.EditingSession
import com.craftexpress.app.editing.persistence.EditSessionSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExifFrameFormatterTest {

    @Test
    fun formatsFullFujifilmExifMetadataLineAccurately() {
        val details = PhotoExifDetails(
            displayName = "DSCF0123.JPG",
            dimensions = "6000 × 4000",
            fileSize = "8.2 MB",
            mimeType = "image/jpeg",
            dateTaken = "Mar 12, 2026",
            camera = "FUJIFILM X-A2",
            focalLength = "35 mm",
            aperture = "f/2",
            exposureTime = "1/250 s",
            iso = "ISO 200",
        )
        val caption = ExifFrameFormatter.format(details)
        assertEquals("FUJIFILM X-A2", caption.cameraTitle)
        assertEquals("35mm  f/2.0  1/250s  ISO 200", caption.specsLine)
        assertEquals("FUJIFILM X-A2  |  35mm  f/2.0  1/250s  ISO 200", caption.combinedLine)
    }

    @Test
    fun handlesPartialAndMissingExifTagsGracefully() {
        val cameraOnly = ExifFrameFormatter.formatFromFields(
            camera = "Sony A7C II",
            focalLength = null,
            aperture = null,
            exposureTime = null,
            iso = null,
        )
        assertEquals("SONY A7C II", cameraOnly.combinedLine)

        val dateFallback = ExifFrameFormatter.formatFromFields(
            camera = null,
            focalLength = null,
            aperture = null,
            exposureTime = null,
            iso = null,
            dateTaken = "Dec 8, 2026",
        )
        assertEquals("Dec 8, 2026", dateFallback.combinedLine)

        val emptyFallback = ExifFrameFormatter.format(null)
        assertNull(emptyFallback.cameraTitle)
        assertEquals(ExifFrameFormatter.DEFAULT_FALLBACK_CAPTION, emptyFallback.combinedLine)
    }

    @Test
    fun frameAdjustmentsSerializeRoundTripAndResetCleanly() {
        val adj = EditAdjustments.Default.withFrame(
            PhotoFrameAdjustments(
                style = PhotoFrameStyle.FUJIFILM_EXIF,
                showMetadata = false,
            ),
        )
        assertTrue(adj.hasFrameChanges)
        val json = EditSessionSerializer.serialize(EditingSession(photoId = "photo-frame", adjustments = adj))
        val restored = EditSessionSerializer.deserialize(json)
        assertEquals(PhotoFrameStyle.FUJIFILM_EXIF, restored.adjustments.frame.style)
        assertFalse(restored.adjustments.frame.showMetadata)

        val reset = adj.resetFrame()
        assertEquals(PhotoFrameAdjustments.Default, reset.frame)
        assertFalse(reset.hasFrameChanges)
    }
}
