package com.craftexpress.app.editing.depth

import androidx.compose.runtime.Immutable

enum class BokehApertureShape(val key: String) {
    CIRCULAR("circular"),
    HEXAGONAL("hexagonal"),
    OCTAGONAL("octagonal"),
    ;

    companion object {
        fun fromKey(key: String?): BokehApertureShape {
            val clean = key?.trim() ?: return CIRCULAR
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) } ?: CIRCULAR
        }
    }
}

/**
 * Physically-inspired depth-based Optical Depth Lens Blur (offline bokeh) parameters.
 *
 * - [focalDepth] in `0f..1f` where `1f` is nearest foreground and `0f` is farthest background.
 * - [blurAmount] `0f` guarantees a strict bit-exact no-op.
 */
@Immutable
data class LensBlurAdjustments(
    val blurAmount: Float = DEFAULT_BLUR_AMOUNT,
    val focalDepth: Float = DEFAULT_FOCAL_DEPTH,
    val focusPointX: Float? = null,
    val focusPointY: Float? = null,
    val focusRange: Float = DEFAULT_FOCUS_RANGE,
    val bokehBoost: Float = DEFAULT_BOKEH_BOOST,
    val apertureShape: BokehApertureShape = BokehApertureShape.CIRCULAR,
) {
    val hasActiveProcessing: Boolean
        get() = blurAmount > 0f

    val isDefault: Boolean
        get() = blurAmount == DEFAULT_BLUR_AMOUNT &&
            focalDepth == DEFAULT_FOCAL_DEPTH &&
            focusPointX == null &&
            focusPointY == null &&
            focusRange == DEFAULT_FOCUS_RANGE &&
            bokehBoost == DEFAULT_BOKEH_BOOST &&
            apertureShape == BokehApertureShape.CIRCULAR

    fun validated(): LensBlurAdjustments {
        val validFx = focusPointX?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)?.let {
            if (it == 0f) 0f else it
        }
        val validFy = focusPointY?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)?.let {
            if (it == 0f) 0f else it
        }
        val hasPair = validFx != null && validFy != null
        return LensBlurAdjustments(
            blurAmount = clampRange(blurAmount, MIN_PERCENT, MAX_PERCENT, DEFAULT_BLUR_AMOUNT),
            focalDepth = clampRange(focalDepth, MIN_DEPTH, MAX_DEPTH, DEFAULT_FOCAL_DEPTH),
            focusPointX = if (hasPair) validFx else null,
            focusPointY = if (hasPair) validFy else null,
            focusRange = clampRange(focusRange, MIN_PERCENT, MAX_PERCENT, DEFAULT_FOCUS_RANGE),
            bokehBoost = clampRange(bokehBoost, MIN_PERCENT, MAX_PERCENT, DEFAULT_BOKEH_BOOST),
            apertureShape = apertureShape,
        )
    }

    companion object {
        const val MIN_PERCENT = 0f
        const val MAX_PERCENT = 100f
        const val MIN_DEPTH = 0f
        const val MAX_DEPTH = 1f

        const val DEFAULT_BLUR_AMOUNT = 0f
        const val DEFAULT_FOCAL_DEPTH = 0.5f
        const val DEFAULT_FOCUS_RANGE = 20f
        const val DEFAULT_BOKEH_BOOST = 0f

        val Default = LensBlurAdjustments()

        private fun clampRange(
            value: Float,
            min: Float,
            max: Float,
            fallback: Float,
        ): Float {
            if (!value.isFinite()) return fallback
            val clamped = value.coerceIn(min, max)
            return if (clamped == 0f) 0f else clamped
        }
    }
}
