package com.craftexpress.app.editing.pipeline

import kotlin.math.roundToInt

/**
 * Deterministic output quantizer for 8-bit ARGB_8888 writes.
 *
 * Uses spatially indexed achromatic TPDF (Triangular Probability Density Function)
 * noise bounded strictly to (-0.499, +0.499) LSB:
 * - Zero chroma noise on grayscale/neutral colors (identical offset across R, G, B).
 * - Exact integer values (0..255) remain unperturbed.
 * - Strip-boundary invariant because noise is seeded by global pixel index `(y * width + x)`.
 * - Never applied on identity passes or alpha channels.
 */
object OutputQuantizer {

    enum class QuantizationMode {
        NEAREST,
        TPDF_ACHROMATIC,
    }

    val DEFAULT_MODE: QuantizationMode = QuantizationMode.TPDF_ACHROMATIC

    private const val MAX_DITHER_AMPLITUDE = 0.499f
    private const val INV_24_BIT = 1.0f / 16_777_216.0f

    fun tpdfOffset(pixelIndex: Int): Float {
        val h1 = fmix32(pixelIndex + 0x9E3779B9.toInt())
        val h2 = fmix32(pixelIndex xor 0x85EBCA6B.toInt())
        val u1 = ((h1 ushr 8) and 0xFFFFFF) * INV_24_BIT
        val u2 = ((h2 ushr 8) and 0xFFFFFF) * INV_24_BIT
        return (u1 - u2) * MAX_DITHER_AMPLITUDE
    }

    fun quantizeChannel(unitValue: Float, ditherOffset: Float): Int =
        (unitValue.coerceIn(0f, 1f) * 255f + ditherOffset)
            .roundToInt()
            .coerceIn(0, 255)

    private fun fmix32(value: Int): Int {
        var h = value
        h = h xor (h ushr 16)
        h *= 0x85EBCA6B.toInt()
        h = h xor (h ushr 13)
        h *= 0xC2B2AE35.toInt()
        h = h xor (h ushr 16)
        return h
    }
}
