package com.craftexpress.app.editing.grading

import androidx.compose.runtime.Immutable

/**
 * Per-zone Hue, Saturation, and Luminance offsets for 3-way Color Grading.
 */
@Immutable
data class ColorWheelAdjustment(
    val hue: Float = 0f,
    val saturation: Float = 0f,
    val luminance: Float = 0f,
) {
    val isIdentity: Boolean
        get() = saturation == 0f && luminance == 0f

    fun validated(): ColorWheelAdjustment = ColorWheelAdjustment(
        hue = normalizeHue(hue),
        saturation = clampRange(saturation, MIN_SATURATION, MAX_SATURATION),
        luminance = clampRange(luminance, MIN_LUMINANCE, MAX_LUMINANCE),
    )

    companion object {
        const val MIN_HUE = 0f
        const val MAX_HUE = 360f
        const val MIN_SATURATION = 0f
        const val MAX_SATURATION = 100f
        const val MIN_LUMINANCE = -100f
        const val MAX_LUMINANCE = 100f

        val Default = ColorWheelAdjustment()

        fun normalizeHue(hue: Float): Float {
            if (!hue.isFinite()) return MIN_HUE
            val wrapped = ((hue % MAX_HUE) + MAX_HUE) % MAX_HUE
            return if (wrapped >= MAX_HUE || wrapped == 0f) 0f else wrapped
        }

        private fun clampRange(
            value: Float,
            min: Float,
            max: Float,
        ): Float {
            if (!value.isFinite()) return 0f
            val clamped = value.coerceIn(min, max)
            return if (clamped == 0f) 0f else clamped
        }
    }
}
