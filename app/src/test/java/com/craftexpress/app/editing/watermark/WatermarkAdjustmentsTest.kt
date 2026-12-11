package com.craftexpress.app.editing.watermark

import com.craftexpress.app.editing.frame.PhotoFrameAdjustments
import com.craftexpress.app.editing.frame.PhotoFrameStyle
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.model.EditingSession
import com.craftexpress.app.editing.persistence.EditSessionSerializer
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatermarkAdjustmentsTest {

    @Test
    fun anchorLayoutComputesExactPositionsWithinBounds() {
        val cw = 1000f
        val ch = 800f
        val w = 200f
        val h = 60f
        val margin = 5f // 5% of min(1000,800) = 40px

        val tl = WatermarkLayoutMath.computeAnchorRect(cw, ch, w, h, WatermarkAnchor.TOP_LEFT, margin)
        assertEquals(40f, tl.left, 1e-4f)
        assertEquals(40f, tl.top, 1e-4f)

        val tr = WatermarkLayoutMath.computeAnchorRect(cw, ch, w, h, WatermarkAnchor.TOP_RIGHT, margin)
        assertEquals(760f, tr.left, 1e-4f)
        assertEquals(40f, tr.top, 1e-4f)

        val center = WatermarkLayoutMath.computeAnchorRect(cw, ch, w, h, WatermarkAnchor.CENTER, margin)
        assertEquals(400f, center.left, 1e-4f)
        assertEquals(370f, center.top, 1e-4f)

        val bl = WatermarkLayoutMath.computeAnchorRect(cw, ch, w, h, WatermarkAnchor.BOTTOM_LEFT, margin)
        assertEquals(40f, bl.left, 1e-4f)
        assertEquals(700f, bl.top, 1e-4f)

        val br = WatermarkLayoutMath.computeAnchorRect(cw, ch, w, h, WatermarkAnchor.BOTTOM_RIGHT, margin)
        assertEquals(760f, br.left, 1e-4f)
        assertEquals(700f, br.top, 1e-4f)
    }

    @Test
    fun serializerRoundTripsPerspectiveFrameCustomLutAndWatermarkCleanly() {
        val adj = EditAdjustments.Default
            .withGeometry(
                GeometryAdjustments(
                    verticalPerspective = -12.5f,
                    horizontalPerspective = 8.4f,
                ),
            )
            .withVision(
                HarmonixVisionAdjustments(
                    customLutId = "lut_test_1",
                    customLutName = "PortraWarm",
                    customLutStrength = 64f,
                ),
            )
            .withFrame(
                PhotoFrameAdjustments(
                    style = PhotoFrameStyle.POLAROID,
                    showMetadata = true,
                ),
            )
            .withWatermark(
                WatermarkAdjustments(
                    mode = WatermarkMode.TEXT,
                    text = "© Alex Studio",
                    textStyle = WatermarkTextStyle.MONOSPACE,
                    colorPreset = WatermarkColorPreset.ACCENT,
                    anchor = WatermarkAnchor.TOP_RIGHT,
                    sizePercent = 22f,
                    opacityPercent = 65f,
                    marginPercent = 6f,
                ),
            )

        assertTrue(adj.hasWatermarkChanges)
        assertFalse(adj.withoutOverlays().hasWatermarkChanges)
        assertFalse(adj.withoutOverlays().hasFrameChanges)

        val json = EditSessionSerializer.serialize(EditingSession(photoId = "ms11e-full", adjustments = adj))
        val restored = EditSessionSerializer.deserialize(json)
        val r = restored.adjustments

        assertEquals(-12.5f, r.geometry.verticalPerspective, 1e-4f)
        assertEquals(8.4f, r.geometry.horizontalPerspective, 1e-4f)
        assertEquals("lut_test_1", r.vision.customLutId)
        assertEquals("PortraWarm", r.vision.customLutName)
        assertEquals(64f, r.vision.customLutStrength, 1e-4f)
        assertEquals(PhotoFrameStyle.POLAROID, r.frame.style)
        assertEquals(WatermarkMode.TEXT, r.watermark.mode)
        assertEquals("© Alex Studio", r.watermark.text)
        assertEquals(WatermarkTextStyle.MONOSPACE, r.watermark.textStyle)
        assertEquals(WatermarkColorPreset.ACCENT, r.watermark.colorPreset)
        assertEquals(WatermarkAnchor.TOP_RIGHT, r.watermark.anchor)
        assertEquals(22f, r.watermark.sizePercent, 1e-4f)
        assertEquals(65f, r.watermark.opacityPercent, 1e-4f)
        assertEquals(6f, r.watermark.marginPercent, 1e-4f)
    }
}
