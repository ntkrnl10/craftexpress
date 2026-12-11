package com.craftexpress.app.ui.editor

import androidx.compose.runtime.Immutable
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments

@Immutable
enum class AdjustmentCategory(val parameters: List<AdjustmentParameter>) {
    LIGHT(
        listOf(
            AdjustmentParameter.EXPOSURE,
            AdjustmentParameter.BRIGHTNESS,
            AdjustmentParameter.CONTRAST,
            AdjustmentParameter.HIGHLIGHTS,
            AdjustmentParameter.SHADOWS,
            AdjustmentParameter.WHITES,
            AdjustmentParameter.BLACKS,
        ),
    ),
    COLOR(
        listOf(
            AdjustmentParameter.TEMPERATURE,
            AdjustmentParameter.TINT,
            AdjustmentParameter.VIBRANCE,
            AdjustmentParameter.SATURATION,
        ),
    ),
    CURVE(emptyList()),
    HSL(emptyList()),
    GRADING(emptyList()),
    DETAIL(emptyList()),
    EFFECTS(emptyList()),
    VISION(emptyList()),
    LENS_BLUR(emptyList()),
    OPTICS(emptyList()),
    PRESETS(emptyList()),
    MASKING(emptyList()),
    FACE(emptyList()),
    RETOUCH(emptyList()),
    CROP(emptyList()),
    FRAME(emptyList()),
    WATERMARK(emptyList()),
    ;

    fun hasModifiedParameters(adjustments: EditAdjustments): Boolean =
        when (this) {
            CURVE -> adjustments.hasToneCurveChanges
            HSL -> adjustments.hasHslChanges
            GRADING -> adjustments.hasColorGradingChanges
            DETAIL -> adjustments.hasDetailChanges
            EFFECTS -> adjustments.hasEffectsChanges
            VISION -> adjustments.hasVisionChanges
            LENS_BLUR -> adjustments.hasLensBlurChanges
            OPTICS -> adjustments.hasOpticsChanges
            PRESETS -> false
            MASKING -> adjustments.hasMaskingChanges
            FACE -> adjustments.hasFaceReshapeChanges
            RETOUCH -> adjustments.hasRetouchChanges
            CROP -> adjustments.hasGeometryChanges
            FRAME -> adjustments.hasFrameChanges
            WATERMARK -> adjustments.hasWatermarkChanges
            else -> parameters.any { adjustments[it] != it.defaultValue }
        }

    companion object {
        fun categoryFor(parameter: AdjustmentParameter): AdjustmentCategory =
            entries.first { parameter in it.parameters }
    }
}
