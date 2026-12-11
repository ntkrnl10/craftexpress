package com.craftexpress.app.editing.masking

import com.craftexpress.app.editing.ai.ColorGuidedInteractiveMaskEngine
import com.craftexpress.app.editing.retouch.NormalizedPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractiveObjectMaskAndRefinementTest {

    @Test
    fun colorGuidedInteractiveSegmenterIsolatesTappedObjectAndExcludesNegativePrompt() {
        val w = 64
        val h = 64
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            when {
                // Bright warm red object on left
                x in 8..26 && y in 16..48 -> (0xFF shl 24) or (220 shl 16) or (45 shl 8) or 40
                // Distractor blue box on right
                x in 38..56 && y in 16..48 -> (0xFF shl 24) or (40 shl 16) or (85 shl 8) or 220
                // Neutral dark gray background
                else -> (0xFF shl 24) or (50 shl 16) or (50 shl 8) or 55
            }
        }

        val mask = ColorGuidedInteractiveMaskEngine.segmentPixels(
            pixels = pixels,
            width = w,
            height = h,
            promptPoints = listOf(
                MaskPromptPoint(x = 17f / 63f, y = 32f / 63f, positive = true),
                MaskPromptPoint(x = 47f / 63f, y = 32f / 63f, positive = false),
            ),
        )

        val tappedCoreAlpha = mask.alphaAt(17, 32)
        val excludedBoxAlpha = mask.alphaAt(47, 32)
        val bgAlpha = mask.alphaAt(2, 2)

        assertTrue("Positive tapped object alpha should be high, was $tappedCoreAlpha", tappedCoreAlpha > 0.7f)
        assertTrue("Excluded object alpha should stay low, was $excludedBoxAlpha", excludedBoxAlpha < 0.35f)
        assertTrue("Unselected background should remain low, was $bgAlpha", bgAlpha < 0.35f)
    }

    @Test
    fun cleanupAiMaskPrunesSmallIslandsAndFillsInteriorPinholes() {
        val w = 64
        val h = 64
        val bytes = ByteArray(w * h)

        // Large central object (30x30 = 900 pixels > min island threshold)
        for (y in 16 until 46) {
            for (x in 16 until 46) {
                bytes[y * w + x] = 255.toByte()
            }
        }
        // Small interior pinhole (2x2 = 4 pixels)
        bytes[28 * w + 28] = 0
        bytes[28 * w + 29] = 0
        bytes[29 * w + 28] = 0
        bytes[29 * w + 29] = 0

        // Tiny stray disconnected foreground island in top-left corner (2x2 = 4 pixels)
        bytes[2 * w + 2] = 255.toByte()
        bytes[2 * w + 3] = 255.toByte()
        bytes[3 * w + 2] = 255.toByte()
        bytes[3 * w + 3] = 255.toByte()

        val cleaned = MaskCleanupProcessor.cleanupAiMask(SoftMaskBuffer(w, h, bytes))

        assertTrue("Primary subject core must remain 1.0", cleaned.alphaAt(22, 22) > 0.9f)
        assertTrue("Interior pinhole should be filled", cleaned.alphaAt(28, 28) > 0.9f)
        assertEquals("Stray micro-island should be pruned", 0f, cleaned.alphaAt(2, 2), 0.01f)
    }

    @Test
    fun refinementBrushStrokesAddFromEmptyAndEraseCleanly() {
        val w = 64
        val h = 64
        val empty = MaskCleanupProcessor.createEmptyMask(w, h)

        val painted = MaskCleanupProcessor.applyRefinementStrokes(
            baseMask = empty,
            strokes = listOf(
                MaskRefinementStroke(
                    id = "s-add",
                    points = listOf(NormalizedPoint(0.25f, 0.5f), NormalizedPoint(0.75f, 0.5f)),
                    radius = 0.12f,
                    feather = 0.35f,
                    erase = false,
                ),
            ),
        )

        assertTrue("Add stroke should raise center alpha > 0.85", painted.alphaAt(32, 32) > 0.85f)
        assertEquals("Far unbrushed corner must remain zero", 0f, painted.alphaAt(2, 2), 0.01f)

        val erased = MaskCleanupProcessor.applyRefinementStrokes(
            baseMask = painted,
            strokes = listOf(
                MaskRefinementStroke(
                    id = "s-erase",
                    points = listOf(NormalizedPoint(0.5f, 0.45f), NormalizedPoint(0.5f, 0.55f)),
                    radius = 0.10f,
                    feather = 0.3f,
                    erase = true,
                ),
            ),
        )

        assertTrue("Erase stroke should clear center pixel", erased.alphaAt(32, 32) < 0.1f)
        assertTrue("Un-erased segment left end should stay painted", erased.alphaAt(18, 32) > 0.8f)
    }
}
