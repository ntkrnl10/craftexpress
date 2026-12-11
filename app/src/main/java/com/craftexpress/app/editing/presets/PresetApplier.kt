package com.craftexpress.app.editing.presets

import com.craftexpress.app.editing.curve.CurvePoint
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.curve.ToneCurveChannel
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.grading.ColorGradingZone
import com.craftexpress.app.editing.grading.ColorWheelAdjustment
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.hsl.HslBandAdjustment
import com.craftexpress.app.editing.hsl.HslColorBand
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.vision.VisionLookProfile
import com.craftexpress.app.editing.vision.VisionToneMapper

/**
 * Pure non-destructive preset application and amount blending.
 *
 * Guarantees:
 * - User [GeometryAdjustments] (Crop / Rotate / Straighten / Flip) is never modified.
 * - Only groups listed in [PhotoPreset.includedGroups] are applied; non-included groups
 *   remain intact from [base].
 * - [amountPercent] in `0f..100f` blends included groups smoothly between neutral defaults
 *   and preset targets.
 */
object PresetApplier {

    fun apply(
        base: EditAdjustments,
        preset: PhotoPreset,
        amountPercent: Float = 100f,
    ): EditAdjustments {
        val t = if (amountPercent.isFinite()) (amountPercent / 100f).coerceIn(0f, 1f) else 1f
        val validBase = base.validated()
        val validPreset = preset.validated()
        val target = validPreset.adjustments
        val groups = validPreset.includedGroups

        val hasLight = PresetGroup.LIGHT in groups
        val hasColor = PresetGroup.COLOR in groups

        val exposure = if (hasLight) lerp(0f, target.exposure, t) else validBase.exposure
        val brightness = if (hasLight) lerp(0f, target.brightness, t) else validBase.brightness
        val contrast = if (hasLight) lerp(0f, target.contrast, t) else validBase.contrast
        val highlights = if (hasLight) lerp(0f, target.highlights, t) else validBase.highlights
        val shadows = if (hasLight) lerp(0f, target.shadows, t) else validBase.shadows
        val whites = if (hasLight) lerp(0f, target.whites, t) else validBase.whites
        val blacks = if (hasLight) lerp(0f, target.blacks, t) else validBase.blacks

        val temperature = if (hasColor) lerp(0f, target.temperature, t) else validBase.temperature
        val tint = if (hasColor) lerp(0f, target.tint, t) else validBase.tint
        val vibrance = if (hasColor) lerp(0f, target.vibrance, t) else validBase.vibrance
        val saturation = if (hasColor) lerp(0f, target.saturation, t) else validBase.saturation

        val toneCurves = if (PresetGroup.CURVE in groups) {
            blendToneCurves(target.toneCurves, t)
        } else {
            validBase.toneCurves
        }

        val hsl = if (PresetGroup.HSL in groups) {
            blendHsl(target.hsl, t)
        } else {
            validBase.hsl
        }

        val colorGrading = if (PresetGroup.GRADING in groups) {
            blendColorGrading(target.colorGrading, t)
        } else {
            validBase.colorGrading
        }

        val detail = if (PresetGroup.DETAIL in groups) {
            blendDetail(target.detail, t)
        } else {
            validBase.detail
        }

        val effects = if (PresetGroup.EFFECTS in groups) {
            blendEffects(target.effects, t)
        } else {
            validBase.effects
        }

        val optics = if (PresetGroup.OPTICS in groups) {
            blendOptics(target.optics, t)
        } else {
            validBase.optics
        }

        val vision = if (PresetGroup.VISION in groups) {
            blendVision(target.vision, t)
        } else {
            validBase.vision
        }

        return EditAdjustments(
            exposure = exposure,
            brightness = brightness,
            contrast = contrast,
            highlights = highlights,
            shadows = shadows,
            whites = whites,
            blacks = blacks,
            temperature = temperature,
            tint = tint,
            saturation = saturation,
            vibrance = vibrance,
            geometry = validBase.geometry,
            toneCurves = toneCurves,
            hsl = hsl,
            colorGrading = colorGrading,
            detail = detail,
            effects = effects,
            optics = optics,
            retouch = validBase.retouch,
            faceReshape = validBase.faceReshape,
            masking = validBase.masking,
            vision = vision,
            lensBlur = validBase.lensBlur,
        ).validated()
    }

    /**
     * Extracts only the adjustments belonging to [includedGroups] with default values
     * for excluded groups and [GeometryAdjustments.Default] for framing safety.
     */
    fun extractForGroups(
        source: EditAdjustments,
        includedGroups: Set<PresetGroup>,
    ): EditAdjustments {
        val valid = source.validated()
        val hasLight = PresetGroup.LIGHT in includedGroups
        val hasColor = PresetGroup.COLOR in includedGroups

        return EditAdjustments(
            exposure = if (hasLight) valid.exposure else 0f,
            brightness = if (hasLight) valid.brightness else 0f,
            contrast = if (hasLight) valid.contrast else 0f,
            highlights = if (hasLight) valid.highlights else 0f,
            shadows = if (hasLight) valid.shadows else 0f,
            whites = if (hasLight) valid.whites else 0f,
            blacks = if (hasLight) valid.blacks else 0f,
            temperature = if (hasColor) valid.temperature else 0f,
            tint = if (hasColor) valid.tint else 0f,
            saturation = if (hasColor) valid.saturation else 0f,
            vibrance = if (hasColor) valid.vibrance else 0f,
            geometry = GeometryAdjustments.Default,
            toneCurves = if (PresetGroup.CURVE in includedGroups) valid.toneCurves else ToneCurveAdjustments.Default,
            hsl = if (PresetGroup.HSL in includedGroups) valid.hsl else HslAdjustments.Default,
            colorGrading = if (PresetGroup.GRADING in includedGroups) valid.colorGrading else ColorGradingAdjustments.Default,
            detail = if (PresetGroup.DETAIL in includedGroups) valid.detail else DetailAdjustments.Default,
            effects = if (PresetGroup.EFFECTS in includedGroups) valid.effects else EffectsAdjustments.Default,
            optics = if (PresetGroup.OPTICS in includedGroups) valid.optics else OpticsAdjustments.Default,
            retouch = RetouchAdjustments.Default,
            faceReshape = FaceReshapeAdjustments.Default,
            masking = MaskingAdjustments.Default,
            vision = if (PresetGroup.VISION in includedGroups) valid.vision else HarmonixVisionAdjustments.Default,
            lensBlur = LensBlurAdjustments.Default,
        ).validated()
    }

    private fun blendToneCurves(
        target: ToneCurveAdjustments,
        t: Float,
    ): ToneCurveAdjustments {
        if (t <= 0f || target.isIdentity) return ToneCurveAdjustments.Default
        if (t >= 1f) return target

        var result = ToneCurveAdjustments.Default
        for (channel in ToneCurveChannel.entries) {
            if (target.isChannelIdentity(channel)) continue
            val blended = target[channel].map { pt ->
                CurvePoint(
                    x = pt.x,
                    y = lerp(pt.x, pt.y, t),
                )
            }
            result = result.withChannel(channel, blended)
        }
        return result.validated()
    }

    private fun blendHsl(
        target: HslAdjustments,
        t: Float,
    ): HslAdjustments {
        if (t <= 0f || target.isIdentity) return HslAdjustments.Default
        if (t >= 1f) return target

        var result = HslAdjustments.Default
        for (band in HslColorBand.entries) {
            val adj = target[band]
            if (adj.isDefault) continue
            result = result.withBand(
                band,
                HslBandAdjustment(
                    hue = lerp(0f, adj.hue, t),
                    saturation = lerp(0f, adj.saturation, t),
                    luminance = lerp(0f, adj.luminance, t),
                ),
            )
        }
        return result.validated()
    }

    private fun blendColorGrading(
        target: ColorGradingAdjustments,
        t: Float,
    ): ColorGradingAdjustments {
        if (t <= 0f || target.isIdentity) return ColorGradingAdjustments.Default
        if (t >= 1f) return target

        var result = ColorGradingAdjustments.Default
        for (zone in ColorGradingZone.entries) {
            val wheel = target[zone]
            if (wheel.isIdentity) continue
            result = result.withZone(
                zone,
                ColorWheelAdjustment(
                    hue = wheel.hue,
                    saturation = lerp(0f, wheel.saturation, t),
                    luminance = lerp(0f, wheel.luminance, t),
                ),
            )
        }
        return result
            .withBlending(lerp(ColorGradingAdjustments.DEFAULT_BLENDING, target.blending, t))
            .withBalance(lerp(ColorGradingAdjustments.DEFAULT_BALANCE, target.balance, t))
            .validated()
    }

    private fun blendDetail(
        target: DetailAdjustments,
        t: Float,
    ): DetailAdjustments {
        if (t <= 0f || target.isIdentity) return DetailAdjustments.Default
        if (t >= 1f) return target

        return DetailAdjustments(
            sharpening = lerp(DetailAdjustments.DEFAULT_SHARPENING, target.sharpening, t),
            sharpeningRadius = lerp(DetailAdjustments.DEFAULT_SHARPENING_RADIUS, target.sharpeningRadius, t),
            sharpeningMasking = lerp(DetailAdjustments.DEFAULT_SHARPENING_MASKING, target.sharpeningMasking, t),
            luminanceNoiseReduction = lerp(DetailAdjustments.DEFAULT_LUMINANCE_NR, target.luminanceNoiseReduction, t),
            colorNoiseReduction = lerp(DetailAdjustments.DEFAULT_COLOR_NR, target.colorNoiseReduction, t),
        ).validated()
    }

    private fun blendEffects(
        target: EffectsAdjustments,
        t: Float,
    ): EffectsAdjustments {
        if (t <= 0f || target.isIdentity) return EffectsAdjustments.Default
        if (t >= 1f) return target

        return EffectsAdjustments(
            texture = lerp(EffectsAdjustments.DEFAULT_PRESENCE, target.texture, t),
            clarity = lerp(EffectsAdjustments.DEFAULT_PRESENCE, target.clarity, t),
            dehaze = lerp(EffectsAdjustments.DEFAULT_PRESENCE, target.dehaze, t),
            vignetteAmount = lerp(EffectsAdjustments.DEFAULT_VIGNETTE_AMOUNT, target.vignetteAmount, t),
            vignetteMidpoint = lerp(EffectsAdjustments.DEFAULT_VIGNETTE_MIDPOINT, target.vignetteMidpoint, t),
            vignetteFeather = lerp(EffectsAdjustments.DEFAULT_VIGNETTE_FEATHER, target.vignetteFeather, t),
            grainAmount = lerp(EffectsAdjustments.DEFAULT_GRAIN_AMOUNT, target.grainAmount, t),
            grainSize = lerp(EffectsAdjustments.DEFAULT_GRAIN_SIZE, target.grainSize, t),
            glowAmount = lerp(EffectsAdjustments.DEFAULT_GLOW_AMOUNT, target.glowAmount, t),
            glowRadius = lerp(EffectsAdjustments.DEFAULT_GLOW_RADIUS, target.glowRadius, t),
        ).validated()
    }

    private fun blendOptics(
        target: OpticsAdjustments,
        t: Float,
    ): OpticsAdjustments {
        if (t <= 0f || target.isIdentity) return OpticsAdjustments.Default
        if (t >= 1f) return target

        return OpticsAdjustments(
            removeChromaticAberration = target.removeChromaticAberration && t >= 0.5f,
            defringeAmount = lerp(OpticsAdjustments.DEFAULT_DEFRINGE_AMOUNT, target.defringeAmount, t),
            enableLensCorrection = target.enableLensCorrection && t >= 0.5f,
            distortion = lerp(OpticsAdjustments.DEFAULT_DISTORTION, target.distortion, t),
            lensVignette = lerp(OpticsAdjustments.DEFAULT_LENS_VIGNETTE, target.lensVignette, t),
        ).validated()
    }

    private fun blendVision(
        target: HarmonixVisionAdjustments,
        t: Float,
    ): HarmonixVisionAdjustments {
        if (t <= 0f || target.isDefault) return HarmonixVisionAdjustments.Default
        if (t >= 1f) return target

        return HarmonixVisionAdjustments(
            toneMapper = if (t >= 0.5f) target.toneMapper else VisionToneMapper.NONE,
            lookProfile = if (t > 0f) target.lookProfile else VisionLookProfile.NONE,
            lookStrength = lerp(0f, target.lookStrength, t),
            highlightRollOff = lerp(HarmonixVisionAdjustments.DEFAULT_HIGHLIGHT_ROLL_OFF, target.highlightRollOff, t),
            halationIntensity = lerp(HarmonixVisionAdjustments.DEFAULT_HALATION_INTENSITY, target.halationIntensity, t),
            halationThreshold = lerp(HarmonixVisionAdjustments.DEFAULT_HALATION_THRESHOLD, target.halationThreshold, t),
            halationRadius = lerp(HarmonixVisionAdjustments.DEFAULT_HALATION_RADIUS, target.halationRadius, t),
            referenceMatch = if (t > 0f) target.referenceMatch else null,
            referenceMatchStrength = lerp(
                HarmonixVisionAdjustments.DEFAULT_REFERENCE_MATCH_STRENGTH,
                target.referenceMatchStrength,
                t,
            ),
        ).validated()
    }

    private fun lerp(start: Float, end: Float, t: Float): Float =
        start + (end - start) * t
}
