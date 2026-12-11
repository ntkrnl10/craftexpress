package com.craftexpress.app.editing.model

import androidx.compose.runtime.Immutable
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.curve.ToneCurveChannel
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.frame.PhotoFrameAdjustments
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.grading.ColorGradingZone
import com.craftexpress.app.editing.grading.ColorWheelAdjustment
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.hsl.HslBandAdjustment
import com.craftexpress.app.editing.hsl.HslColorBand
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.watermark.WatermarkAdjustments

@Immutable
data class EditAdjustments(
    val exposure: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    val geometry: GeometryAdjustments = GeometryAdjustments.Default,
    val toneCurves: ToneCurveAdjustments = ToneCurveAdjustments.Default,
    val hsl: HslAdjustments = HslAdjustments.Default,
    val colorGrading: ColorGradingAdjustments = ColorGradingAdjustments.Default,
    val detail: DetailAdjustments = DetailAdjustments.Default,
    val effects: EffectsAdjustments = EffectsAdjustments.Default,
    val optics: OpticsAdjustments = OpticsAdjustments.Default,
    val retouch: RetouchAdjustments = RetouchAdjustments.Default,
    val faceReshape: FaceReshapeAdjustments = FaceReshapeAdjustments.Default,
    val masking: MaskingAdjustments = MaskingAdjustments.Default,
    val vision: HarmonixVisionAdjustments = HarmonixVisionAdjustments.Default,
    val lensBlur: LensBlurAdjustments = LensBlurAdjustments.Default,
    val frame: PhotoFrameAdjustments = PhotoFrameAdjustments.Default,
    val watermark: WatermarkAdjustments = WatermarkAdjustments.Default,
) {
    val hasToneCurveChanges: Boolean
        get() = !toneCurves.isIdentity

    val hasHslChanges: Boolean
        get() = !hsl.isIdentity

    val hasColorGradingChanges: Boolean
        get() = !colorGrading.isIdentity

    val hasDetailChanges: Boolean
        get() = !detail.isIdentity

    val hasEffectsChanges: Boolean
        get() = !effects.isIdentity

    val hasOpticsChanges: Boolean
        get() = !optics.isIdentity

    val hasRetouchChanges: Boolean
        get() = !retouch.isDefault

    val hasFaceReshapeChanges: Boolean
        get() = faceReshape.hasActiveWarp

    val hasMaskingChanges: Boolean
        get() = masking.hasActiveEffect

    val hasVisionChanges: Boolean
        get() = vision.hasActiveProcessing

    val hasLensBlurChanges: Boolean
        get() = lensBlur.hasActiveProcessing

    val hasSpatialChanges: Boolean
        get() = hasDetailChanges || effects.hasSpatialEffects

    val hasPointPixelChanges: Boolean
        get() = exposure != 0f ||
            brightness != 0f ||
            contrast != 0f ||
            highlights != 0f ||
            shadows != 0f ||
            whites != 0f ||
            blacks != 0f ||
            temperature != 0f ||
            tint != 0f ||
            saturation != 0f ||
            vibrance != 0f ||
            hasToneCurveChanges ||
            hasHslChanges ||
            hasColorGradingChanges

    val hasTonalOrColorChanges: Boolean
        get() = hasOpticsChanges || hasPointPixelChanges || hasDetailChanges || hasEffectsChanges || hasVisionChanges || hasLensBlurChanges

    val hasGeometryChanges: Boolean
        get() = !geometry.isIdentity

    val hasFrameChanges: Boolean
        get() = frame.hasActiveFrame

    val hasWatermarkChanges: Boolean
        get() = watermark.hasActiveWatermark

    val isDefault: Boolean
        get() = !hasTonalOrColorChanges &&
            !hasGeometryChanges &&
            !hasRetouchChanges &&
            faceReshape.isDefault &&
            masking.isDefault &&
            vision.isDefault &&
            lensBlur.isDefault &&
            frame.isDefault &&
            watermark.isDefault

    val hasChanges: Boolean
        get() = !isDefault

    operator fun get(parameter: AdjustmentParameter): Float = when (parameter) {
        AdjustmentParameter.EXPOSURE -> exposure
        AdjustmentParameter.BRIGHTNESS -> brightness
        AdjustmentParameter.CONTRAST -> contrast
        AdjustmentParameter.HIGHLIGHTS -> highlights
        AdjustmentParameter.SHADOWS -> shadows
        AdjustmentParameter.WHITES -> whites
        AdjustmentParameter.BLACKS -> blacks
        AdjustmentParameter.TEMPERATURE -> temperature
        AdjustmentParameter.TINT -> tint
        AdjustmentParameter.SATURATION -> saturation
        AdjustmentParameter.VIBRANCE -> vibrance
    }

    fun withValue(parameter: AdjustmentParameter, value: Float): EditAdjustments {
        val clamped = parameter.clamp(value)
        return when (parameter) {
            AdjustmentParameter.EXPOSURE -> copy(exposure = clamped)
            AdjustmentParameter.BRIGHTNESS -> copy(brightness = clamped)
            AdjustmentParameter.CONTRAST -> copy(contrast = clamped)
            AdjustmentParameter.HIGHLIGHTS -> copy(highlights = clamped)
            AdjustmentParameter.SHADOWS -> copy(shadows = clamped)
            AdjustmentParameter.WHITES -> copy(whites = clamped)
            AdjustmentParameter.BLACKS -> copy(blacks = clamped)
            AdjustmentParameter.TEMPERATURE -> copy(temperature = clamped)
            AdjustmentParameter.TINT -> copy(tint = clamped)
            AdjustmentParameter.SATURATION -> copy(saturation = clamped)
            AdjustmentParameter.VIBRANCE -> copy(vibrance = clamped)
        }
    }

    fun resetParameter(parameter: AdjustmentParameter): EditAdjustments =
        withValue(parameter, parameter.defaultValue)

    fun withGeometry(geometry: GeometryAdjustments): EditAdjustments =
        copy(geometry = geometry.validated())

    fun resetGeometry(): EditAdjustments =
        copy(geometry = GeometryAdjustments.Default)

    fun withToneCurves(toneCurves: ToneCurveAdjustments): EditAdjustments =
        copy(toneCurves = toneCurves.validated())

    fun resetToneCurveChannel(channel: ToneCurveChannel): EditAdjustments =
        copy(toneCurves = toneCurves.resetChannel(channel))

    fun resetToneCurves(): EditAdjustments =
        copy(toneCurves = ToneCurveAdjustments.Default)

    fun withHsl(hsl: HslAdjustments): EditAdjustments =
        copy(hsl = hsl.validated())

    fun withHslBand(
        band: HslColorBand,
        adjustment: HslBandAdjustment,
    ): EditAdjustments = copy(hsl = hsl.withBand(band, adjustment))

    fun resetHslBand(band: HslColorBand): EditAdjustments =
        copy(hsl = hsl.resetBand(band))

    fun resetHsl(): EditAdjustments =
        copy(hsl = HslAdjustments.Default)

    fun withColorGrading(colorGrading: ColorGradingAdjustments): EditAdjustments =
        copy(colorGrading = colorGrading.validated())

    fun withColorGradingZone(
        zone: ColorGradingZone,
        adjustment: ColorWheelAdjustment,
    ): EditAdjustments = copy(colorGrading = colorGrading.withZone(zone, adjustment))

    fun resetColorGradingZone(zone: ColorGradingZone): EditAdjustments =
        copy(colorGrading = colorGrading.resetZone(zone))

    fun resetColorGrading(): EditAdjustments =
        copy(colorGrading = ColorGradingAdjustments.Default)

    fun withDetail(detail: DetailAdjustments): EditAdjustments =
        copy(detail = detail.validated())

    fun resetDetail(): EditAdjustments =
        copy(detail = DetailAdjustments.Default)

    fun withEffects(effects: EffectsAdjustments): EditAdjustments =
        copy(effects = effects.validated())

    fun resetPresence(): EditAdjustments =
        copy(effects = effects.resetPresence())

    fun resetFilmFx(): EditAdjustments =
        copy(effects = effects.resetFilmFx())

    fun resetEffects(): EditAdjustments =
        copy(effects = EffectsAdjustments.Default)

    fun withOptics(optics: OpticsAdjustments): EditAdjustments =
        copy(optics = optics.validated())

    fun resetOptics(): EditAdjustments =
        copy(optics = OpticsAdjustments.Default)

    fun withRetouch(retouch: RetouchAdjustments): EditAdjustments =
        copy(retouch = retouch.validated())

    fun resetRetouch(): EditAdjustments =
        copy(retouch = RetouchAdjustments.Default)

    fun withFaceReshape(faceReshape: FaceReshapeAdjustments): EditAdjustments =
        copy(faceReshape = faceReshape.validated())

    fun resetFaceReshape(): EditAdjustments =
        copy(faceReshape = FaceReshapeAdjustments.Default)

    fun withMasking(masking: MaskingAdjustments): EditAdjustments =
        copy(masking = masking.validated())

    fun resetMasking(): EditAdjustments =
        copy(masking = MaskingAdjustments.Default)

    fun withVision(vision: HarmonixVisionAdjustments): EditAdjustments =
        copy(vision = vision.validated())

    fun resetVision(): EditAdjustments =
        copy(vision = HarmonixVisionAdjustments.Default)

    fun withLensBlur(lensBlur: LensBlurAdjustments): EditAdjustments =
        copy(lensBlur = lensBlur.validated())

    fun resetLensBlur(): EditAdjustments =
        copy(lensBlur = LensBlurAdjustments.Default)

    fun withFrame(frame: PhotoFrameAdjustments): EditAdjustments =
        copy(frame = frame.validated())

    fun resetFrame(): EditAdjustments =
        copy(frame = PhotoFrameAdjustments.Default)

    fun withWatermark(watermark: WatermarkAdjustments): EditAdjustments =
        copy(watermark = watermark.validated())

    fun resetWatermark(): EditAdjustments =
        copy(watermark = WatermarkAdjustments.Default)

    fun withoutOverlays(): EditAdjustments =
        if (frame == PhotoFrameAdjustments.Default && watermark == WatermarkAdjustments.Default) {
            this
        } else {
            copy(
                frame = PhotoFrameAdjustments.Default,
                watermark = WatermarkAdjustments.Default,
            )
        }

    fun tonalAndColorOnly(): EditAdjustments =
        if (geometry == GeometryAdjustments.Default &&
            frame == PhotoFrameAdjustments.Default &&
            watermark == WatermarkAdjustments.Default
        ) {
            this
        } else {
            copy(
                geometry = GeometryAdjustments.Default,
                frame = PhotoFrameAdjustments.Default,
                watermark = WatermarkAdjustments.Default,
            )
        }

    fun validated(): EditAdjustments = EditAdjustments(
        exposure = AdjustmentParameter.EXPOSURE.clamp(exposure),
        brightness = AdjustmentParameter.BRIGHTNESS.clamp(brightness),
        contrast = AdjustmentParameter.CONTRAST.clamp(contrast),
        highlights = AdjustmentParameter.HIGHLIGHTS.clamp(highlights),
        shadows = AdjustmentParameter.SHADOWS.clamp(shadows),
        whites = AdjustmentParameter.WHITES.clamp(whites),
        blacks = AdjustmentParameter.BLACKS.clamp(blacks),
        temperature = AdjustmentParameter.TEMPERATURE.clamp(temperature),
        tint = AdjustmentParameter.TINT.clamp(tint),
        saturation = AdjustmentParameter.SATURATION.clamp(saturation),
        vibrance = AdjustmentParameter.VIBRANCE.clamp(vibrance),
        geometry = geometry.validated(),
        toneCurves = toneCurves.validated(),
        hsl = hsl.validated(),
        colorGrading = colorGrading.validated(),
        detail = detail.validated(),
        effects = effects.validated(),
        optics = optics.validated(),
        retouch = retouch.validated(),
        faceReshape = faceReshape.validated(),
        masking = masking.validated(),
        vision = vision.validated(),
        lensBlur = lensBlur.validated(),
        frame = frame.validated(),
        watermark = watermark.validated(),
    )

    fun modifiedParameters(): Set<AdjustmentParameter> = buildSet {
        for (parameter in AdjustmentParameter.entries) {
            if (get(parameter) != parameter.defaultValue) {
                add(parameter)
            }
        }
    }

    fun toMap(): Map<AdjustmentParameter, Float> =
        AdjustmentParameter.entries.associateWith { get(it) }

    companion object {
        val Default = EditAdjustments()

        fun fromMap(values: Map<AdjustmentParameter, Float>): EditAdjustments {
            var result = Default
            for ((parameter, value) in values) {
                result = result.withValue(parameter, value)
            }
            return result
        }
    }
}
