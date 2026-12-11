package com.craftexpress.app.editing.masking

import androidx.compose.runtime.Immutable
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.SkinSmoothStroke

/**
 * Selects which region of the segmentation matte receives local mask adjustments.
 */
enum class MaskTarget(val key: String) {
    SUBJECT("subject"),
    BACKGROUND("background"),
    ;

    companion object {
        fun fromKey(key: String?): MaskTarget =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: SUBJECT
    }
}

/**
 * Determines how the base mask matte is constructed before refinement brush strokes and edge feathering.
 */
enum class MaskSourceMode(val key: String) {
    AUTO_SUBJECT("auto_subject"),
    OBJECT_TAP("object_tap"),
    MANUAL_BRUSH("manual_brush"),
    FACE_SKIN("face_skin"),
    ;

    companion object {
        fun fromKey(key: String?): MaskSourceMode =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: AUTO_SUBJECT
    }
}

/**
 * Normalized tap prompt coordinate in full-source image space `[0f, 1f]²` used by interactive
 * object segmentation (`+` include or `-` exclude).
 */
@Immutable
data class MaskPromptPoint(
    val x: Float,
    val y: Float,
    val positive: Boolean = true,
) {
    fun validated(): MaskPromptPoint = MaskPromptPoint(
        x = if (x.isFinite()) x.coerceIn(0f, 1f) else 0.5f,
        y = if (y.isFinite()) y.coerceIn(0f, 1f) else 0.5f,
        positive = positive,
    )
}

/**
 * Brush mode for manual masking or refining an AI/object mask.
 */
enum class MaskStrokeMode(val key: String) {
    ADD("add"),
    ERASE("erase"),
    ;

    companion object {
        fun fromKey(key: String?): MaskStrokeMode =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: ADD
    }
}

/**
 * Resolution-independent manual Add/Erase paint stroke in source-normalized coordinates `[0f, 1f]²`.
 */
@Immutable
data class MaskRefinementStroke(
    val id: String = "",
    val points: List<NormalizedPoint>,
    val radius: Float = DEFAULT_RADIUS,
    val feather: Float = DEFAULT_FEATHER,
    val erase: Boolean = false,
) {
    fun validated(): MaskRefinementStroke {
        val cleanPoints = points.map { it.validated() }.take(SkinSmoothStroke.MAX_POINTS_PER_STROKE)
        return MaskRefinementStroke(
            id = id.trim(),
            points = cleanPoints,
            radius = if (radius.isFinite()) radius.coerceIn(MIN_RADIUS, MAX_RADIUS) else DEFAULT_RADIUS,
            feather = if (feather.isFinite()) feather.coerceIn(0f, 1f) else DEFAULT_FEATHER,
            erase = erase,
        )
    }

    companion object {
        const val MIN_RADIUS: Float = 0.008f
        const val MAX_RADIUS: Float = 0.16f
        const val DEFAULT_RADIUS: Float = 0.045f
        const val DEFAULT_FEATHER: Float = 0.45f
        const val MAX_STROKES: Int = 128
    }
}

/**
 * Optional luminance range gate constraining local adjustments inside the masked region
 * to pixels whose working luminance falls within `[minLuma, maxLuma]`.
 */
@Immutable
data class LuminanceRangeMask(
    val enabled: Boolean = false,
    val minLuma: Float = 0f,
    val maxLuma: Float = 1f,
    val feather: Float = DEFAULT_FEATHER,
) {
    fun validated(): LuminanceRangeMask {
        val rawMin = if (minLuma.isFinite()) minLuma.coerceIn(0f, 1f) else 0f
        val rawMax = if (maxLuma.isFinite()) maxLuma.coerceIn(0f, 1f) else 1f
        val safeMin = minOf(rawMin, rawMax)
        val safeMax = maxOf(rawMin, rawMax)
        val safeFeather = if (feather.isFinite()) {
            feather.coerceIn(MIN_FEATHER, MAX_FEATHER)
        } else {
            DEFAULT_FEATHER
        }
        return LuminanceRangeMask(
            enabled = enabled,
            minLuma = safeMin,
            maxLuma = safeMax,
            feather = safeFeather,
        )
    }

    /**
     * Evaluates smooth range weight in `[0f, 1f]` for working luminance [luma].
     */
    fun evaluate(luma: Float): Float {
        if (!enabled) return 1f
        val y = luma.coerceIn(0f, 1f)
        val f = feather.coerceIn(MIN_FEATHER, MAX_FEATHER)
        val low = if (minLuma <= 0f) {
            1f
        } else {
            smoothstep(minLuma - f, minLuma, y)
        }
        val high = if (maxLuma >= 1f) {
            1f
        } else {
            1f - smoothstep(maxLuma, maxLuma + f, y)
        }
        return (low * high).coerceIn(0f, 1f)
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    companion object {
        const val MIN_FEATHER: Float = 0.01f
        const val MAX_FEATHER: Float = 0.5f
        const val DEFAULT_FEATHER: Float = 0.15f
        val Default: LuminanceRangeMask = LuminanceRangeMask()
    }
}

/**
 * Localized non-destructive tone, color, and halo-free blur parameters applied through a mask.
 */
@Immutable
data class LocalMaskAdjustments(
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val temperature: Float = 0f,
    val saturation: Float = 0f,
    val blurAmount: Float = 0f,
) {
    val hasToneOrColorChanges: Boolean
        get() = exposure != 0f ||
            contrast != 0f ||
            highlights != 0f ||
            shadows != 0f ||
            temperature != 0f ||
            saturation != 0f

    val hasBlur: Boolean
        get() = blurAmount > 0f

    val isDefault: Boolean
        get() = !hasToneOrColorChanges && !hasBlur

    fun validated(): LocalMaskAdjustments = LocalMaskAdjustments(
        exposure = finiteOrZero(exposure).coerceIn(MIN_EXPOSURE, MAX_EXPOSURE),
        contrast = finiteOrZero(contrast).coerceIn(MIN_PERCENT, MAX_PERCENT),
        highlights = finiteOrZero(highlights).coerceIn(MIN_PERCENT, MAX_PERCENT),
        shadows = finiteOrZero(shadows).coerceIn(MIN_PERCENT, MAX_PERCENT),
        temperature = finiteOrZero(temperature).coerceIn(MIN_PERCENT, MAX_PERCENT),
        saturation = finiteOrZero(saturation).coerceIn(MIN_PERCENT, MAX_PERCENT),
        blurAmount = finiteOrZero(blurAmount).coerceIn(0f, MAX_PERCENT),
    )

    fun toEditAdjustments(): EditAdjustments = EditAdjustments(
        exposure = exposure,
        contrast = contrast,
        highlights = highlights,
        shadows = shadows,
        temperature = temperature,
        saturation = saturation,
    )

    private fun finiteOrZero(v: Float): Float = if (v.isFinite()) v else 0f

    companion object {
        const val MIN_EXPOSURE: Float = -2f
        const val MAX_EXPOSURE: Float = 2f
        const val MIN_PERCENT: Float = -100f
        const val MAX_PERCENT: Float = 100f
        val Default: LocalMaskAdjustments = LocalMaskAdjustments()
    }
}

/**
 * Non-destructive Subject / Background / Object / Brush / Face masking configuration persisted with the photo.
 */
@Immutable
data class MaskingAdjustments(
    val enabled: Boolean = false,
    val target: MaskTarget = MaskTarget.SUBJECT,
    val sourceMode: MaskSourceMode = MaskSourceMode.AUTO_SUBJECT,
    val promptPoints: List<MaskPromptPoint> = emptyList(),
    val refinementStrokes: List<MaskRefinementStroke> = emptyList(),
    val feather: Float = DEFAULT_FEATHER,
    val luminanceRange: LuminanceRangeMask = LuminanceRangeMask.Default,
    val adjustments: LocalMaskAdjustments = LocalMaskAdjustments.Default,
) {
    val hasActiveEffect: Boolean
        get() = enabled && !adjustments.isDefault

    val isDefault: Boolean
        get() = !enabled &&
            target == MaskTarget.SUBJECT &&
            sourceMode == MaskSourceMode.AUTO_SUBJECT &&
            promptPoints.isEmpty() &&
            refinementStrokes.isEmpty() &&
            feather == DEFAULT_FEATHER &&
            luminanceRange == LuminanceRangeMask.Default &&
            adjustments.isDefault

    fun validated(): MaskingAdjustments {
        val validFeather = if (feather.isFinite()) feather.coerceIn(0f, 1f) else DEFAULT_FEATHER
        val validPrompts = promptPoints
            .map { it.validated() }
            .take(MAX_PROMPT_POINTS)
        val validStrokes = refinementStrokes
            .map { it.validated() }
            .filter { it.points.isNotEmpty() }
            .take(MaskRefinementStroke.MAX_STROKES)
        return MaskingAdjustments(
            enabled = enabled,
            target = target,
            sourceMode = sourceMode,
            promptPoints = validPrompts,
            refinementStrokes = validStrokes,
            feather = validFeather,
            luminanceRange = luminanceRange.validated(),
            adjustments = adjustments.validated(),
        )
    }

    companion object {
        const val DEFAULT_FEATHER: Float = 0.25f
        const val MAX_PROMPT_POINTS: Int = 16
        val Default: MaskingAdjustments = MaskingAdjustments()
    }
}
