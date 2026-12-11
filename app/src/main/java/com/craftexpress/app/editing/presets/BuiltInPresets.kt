package com.craftexpress.app.editing.presets

import com.craftexpress.app.editing.curve.CurvePoint
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.grading.ColorWheelAdjustment
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.hsl.HslBandAdjustment
import com.craftexpress.app.editing.model.EditAdjustments

/**
 * Curated read-only starter presets built purely on MS6–MS8A [EditAdjustments].
 */
object BuiltInPresets {

    val all: List<PhotoPreset> = listOf(
        PhotoPreset(
            id = "builtin_clean_vivid",
            name = "Clean Vivid",
            isBuiltIn = true,
            includedGroups = PresetGroup.DEFAULT_INCLUDED_GROUPS,
            adjustments = EditAdjustments(
                exposure = 0.15f,
                contrast = 16f,
                highlights = -22f,
                shadows = 18f,
                vibrance = 24f,
                saturation = 8f,
                detail = DetailAdjustments(
                    sharpening = 28f,
                    sharpeningRadius = 1.1f,
                    sharpeningMasking = 25f,
                ),
                effects = EffectsAdjustments(
                    texture = 14f,
                    clarity = 12f,
                ),
            ),
        ),
        PhotoPreset(
            id = "builtin_warm_film",
            name = "Warm Film",
            isBuiltIn = true,
            includedGroups = PresetGroup.DEFAULT_INCLUDED_GROUPS,
            adjustments = EditAdjustments(
                contrast = -10f,
                highlights = -18f,
                shadows = 16f,
                temperature = 18f,
                tint = 4f,
                saturation = -8f,
                vibrance = 14f,
                toneCurves = ToneCurveAdjustments(
                    rgb = listOf(
                        CurvePoint(0f, 0.04f),
                        CurvePoint(0.25f, 0.24f),
                        CurvePoint(0.75f, 0.78f),
                        CurvePoint(1f, 0.96f),
                    ),
                ),
                colorGrading = ColorGradingAdjustments(
                    shadows = ColorWheelAdjustment(hue = 38f, saturation = 18f, luminance = 2f),
                    highlights = ColorWheelAdjustment(hue = 46f, saturation = 16f, luminance = 0f),
                    blending = 60f,
                ),
                effects = EffectsAdjustments(
                    vignetteAmount = -18f,
                    grainAmount = 22f,
                    grainSize = 32f,
                    glowAmount = 14f,
                ),
            ),
        ),
        PhotoPreset(
            id = "builtin_matte_fade",
            name = "Matte Fade",
            isBuiltIn = true,
            includedGroups = PresetGroup.DEFAULT_INCLUDED_GROUPS,
            adjustments = EditAdjustments(
                contrast = -16f,
                highlights = -25f,
                shadows = 24f,
                blacks = 14f,
                saturation = -14f,
                toneCurves = ToneCurveAdjustments(
                    rgb = listOf(
                        CurvePoint(0f, 0.09f),
                        CurvePoint(0.28f, 0.28f),
                        CurvePoint(0.76f, 0.76f),
                        CurvePoint(1f, 0.93f),
                    ),
                ),
                effects = EffectsAdjustments(
                    clarity = -10f,
                    vignetteAmount = -24f,
                    grainAmount = 16f,
                ),
            ),
        ),
        PhotoPreset(
            id = "builtin_monochrome_contrast",
            name = "Monochrome Contrast",
            isBuiltIn = true,
            includedGroups = PresetGroup.DEFAULT_INCLUDED_GROUPS,
            adjustments = EditAdjustments(
                contrast = 34f,
                highlights = -20f,
                shadows = 16f,
                whites = 14f,
                blacks = -14f,
                saturation = -100f,
                detail = DetailAdjustments(
                    sharpening = 32f,
                    sharpeningMasking = 20f,
                ),
                effects = EffectsAdjustments(
                    clarity = 28f,
                    vignetteAmount = -26f,
                    grainAmount = 20f,
                    grainSize = 28f,
                ),
            ),
        ),
        PhotoPreset(
            id = "builtin_cool_cinema",
            name = "Cool Cinema",
            isBuiltIn = true,
            includedGroups = PresetGroup.DEFAULT_INCLUDED_GROUPS,
            adjustments = EditAdjustments(
                contrast = 18f,
                highlights = -24f,
                shadows = 12f,
                temperature = -14f,
                tint = -4f,
                vibrance = 10f,
                saturation = -10f,
                hsl = HslAdjustments(
                    orange = HslBandAdjustment(hue = -4f, saturation = 8f, luminance = 4f),
                    blue = HslBandAdjustment(hue = -8f, saturation = -12f, luminance = -8f),
                ),
                colorGrading = ColorGradingAdjustments(
                    shadows = ColorWheelAdjustment(hue = 200f, saturation = 28f, luminance = -4f),
                    highlights = ColorWheelAdjustment(hue = 38f, saturation = 20f, luminance = 2f),
                    blending = 55f,
                    balance = -12f,
                ),
                effects = EffectsAdjustments(
                    dehaze = 12f,
                    vignetteAmount = -22f,
                ),
            ),
        ),
        PhotoPreset(
            id = "builtin_golden_hour",
            name = "Golden Hour",
            isBuiltIn = true,
            includedGroups = PresetGroup.DEFAULT_INCLUDED_GROUPS,
            adjustments = EditAdjustments(
                exposure = 0.20f,
                highlights = -20f,
                shadows = 22f,
                temperature = 28f,
                tint = 8f,
                vibrance = 22f,
                hsl = HslAdjustments(
                    yellow = HslBandAdjustment(hue = -12f, saturation = 16f, luminance = 6f),
                    green = HslBandAdjustment(hue = -18f, saturation = -12f, luminance = 0f),
                ),
                colorGrading = ColorGradingAdjustments(
                    highlights = ColorWheelAdjustment(hue = 42f, saturation = 24f, luminance = 4f),
                    blending = 65f,
                ),
                effects = EffectsAdjustments(
                    glowAmount = 26f,
                    glowRadius = 60f,
                    vignetteAmount = -14f,
                ),
            ),
        ),
        PhotoPreset(
            id = "builtin_crisp_landscape",
            name = "Crisp Landscape",
            isBuiltIn = true,
            includedGroups = PresetGroup.DEFAULT_INCLUDED_GROUPS,
            adjustments = EditAdjustments(
                contrast = 18f,
                highlights = -32f,
                shadows = 28f,
                whites = 10f,
                vibrance = 20f,
                hsl = HslAdjustments(
                    blue = HslBandAdjustment(hue = 0f, saturation = 14f, luminance = -10f),
                    green = HslBandAdjustment(hue = 6f, saturation = 10f, luminance = 0f),
                ),
                detail = DetailAdjustments(
                    sharpening = 42f,
                    sharpeningRadius = 1.2f,
                    sharpeningMasking = 35f,
                ),
                effects = EffectsAdjustments(
                    texture = 24f,
                    clarity = 24f,
                    dehaze = 18f,
                ),
            ),
        ),
    ).map { it.validated() }

    val builtInIds: Set<String> = all.mapTo(HashSet(all.size)) { it.id }
}
