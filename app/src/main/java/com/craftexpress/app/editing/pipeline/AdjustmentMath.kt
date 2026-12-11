package com.craftexpress.app.editing.pipeline

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.curve.ToneCurveMath
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.grading.ColorGradingMath
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.hsl.HslMath
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

object AdjustmentMath {

    private const val INV_2_4 = 1.0f / 2.4f

    class CompiledAdjustments(
        adjustments: EditAdjustments,
        val workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
    ) {
        constructor(
            adjustments: EditAdjustments,
            useDisplayP3Luminance: Boolean,
        ) : this(
            adjustments = adjustments,
            workingColorSpace = if (useDisplayP3Luminance) {
                WorkingColorSpace.DISPLAY_P3
            } else {
                WorkingColorSpace.SRGB
            },
        )

        val lumaR: Float = workingColorSpace.lumaR
        val lumaG: Float = workingColorSpace.lumaG
        val lumaB: Float = workingColorSpace.lumaB
        val isIdentity: Boolean
        val hasWhiteBalance: Boolean
        val hasExposure: Boolean
        val hasTonal: Boolean
        val hasToneCurves: Boolean
        val hasHsl: Boolean
        val hasColorGrading: Boolean
        val hasDetail: Boolean
        val hasEffects: Boolean
        val hasOptics: Boolean
        val hasRetouch: Boolean
        val hasFaceReshape: Boolean
        val hasMasking: Boolean
        val hasVision: Boolean
        val hasLensBlur: Boolean
        val hasSpatialChanges: Boolean
        val hasFinishingEffects: Boolean
        val hasPointChanges: Boolean
        val hasVibrance: Boolean
        val hasSaturation: Boolean

        val wbRedGain: Float
        val wbGreenGain: Float
        val wbBlueGain: Float
        val exposureGain: Float
        val brightnessGamma: Float
        val contrastNorm: Float
        val highlightsNorm: Float
        val shadowsNorm: Float
        val whitesNorm: Float
        val blacksNorm: Float
        val curveLut: ToneCurveMath.CompositeCurveLut?
        val hsl: HslAdjustments
        val colorGrading: ColorGradingMath.CompiledColorGrading
        val detail: DetailAdjustments
        val effects: EffectsAdjustments
        val optics: OpticsAdjustments
        val retouch: RetouchAdjustments
        val faceReshape: FaceReshapeAdjustments
        val masking: MaskingAdjustments
        val vision: HarmonixVisionAdjustments
        val lensBlur: LensBlurAdjustments
        val geometry: GeometryAdjustments
        val vibranceNorm: Float
        val saturationScale: Float

        init {
            val validated = adjustments.validated()
            isIdentity = !validated.hasTonalOrColorChanges &&
                !validated.hasRetouchChanges &&
                !validated.hasFaceReshapeChanges &&
                !validated.hasMaskingChanges &&
                !validated.hasVisionChanges &&
                !validated.hasLensBlurChanges

            val tempNorm = validated.temperature / 100f
            val tintNorm = validated.tint / 100f
            hasWhiteBalance = tempNorm != 0f || tintNorm != 0f
            if (hasWhiteBalance) {
                val rRaw = exp(0.28f * tempNorm + 0.12f * tintNorm)
                val gRaw = exp(-0.18f * tintNorm)
                val bRaw = exp(-0.28f * tempNorm + 0.12f * tintNorm)
                val lumaNorm = lumaR * rRaw + lumaG * gRaw + lumaB * bRaw
                wbRedGain = rRaw / lumaNorm
                wbGreenGain = gRaw / lumaNorm
                wbBlueGain = bRaw / lumaNorm
            } else {
                wbRedGain = 1f
                wbGreenGain = 1f
                wbBlueGain = 1f
            }

            hasExposure = validated.exposure != 0f
            exposureGain = if (hasExposure) 2f.pow(validated.exposure) else 1f

            val brightnessNorm = validated.brightness / 100f
            brightnessGamma = 2f.pow(-brightnessNorm * 0.65f)
            contrastNorm = validated.contrast / 100f
            highlightsNorm = validated.highlights / 100f
            shadowsNorm = validated.shadows / 100f
            whitesNorm = validated.whites / 100f
            blacksNorm = validated.blacks / 100f

            hasTonal = brightnessNorm != 0f ||
                contrastNorm != 0f ||
                highlightsNorm != 0f ||
                shadowsNorm != 0f ||
                whitesNorm != 0f ||
                blacksNorm != 0f

            hasToneCurves = validated.hasToneCurveChanges
            curveLut = if (hasToneCurves) {
                ToneCurveMath.buildCompositeLut(validated.toneCurves)
            } else {
                null
            }

            hasHsl = validated.hasHslChanges
            hsl = validated.hsl

            hasColorGrading = validated.hasColorGradingChanges
            colorGrading = ColorGradingMath.compile(validated.colorGrading, workingColorSpace)

            hasDetail = validated.hasDetailChanges
            detail = validated.detail

            effects = validated.effects
            hasEffects = validated.hasEffectsChanges
            optics = validated.optics
            hasOptics = validated.hasOpticsChanges
            retouch = validated.retouch
            hasRetouch = validated.hasRetouchChanges
            faceReshape = validated.faceReshape
            hasFaceReshape = validated.hasFaceReshapeChanges
            masking = validated.masking
            hasMasking = validated.hasMaskingChanges
            vision = validated.vision
            hasVision = validated.hasVisionChanges
            lensBlur = validated.lensBlur
            hasLensBlur = validated.hasLensBlurChanges
            hasSpatialChanges = hasDetail || effects.hasSpatialEffects
            hasFinishingEffects = effects.hasFinishingEffects
            geometry = validated.geometry

            vibranceNorm = validated.vibrance / 100f
            hasVibrance = vibranceNorm != 0f

            saturationScale = (1f + validated.saturation / 100f).coerceAtLeast(0f)
            hasSaturation = validated.saturation != 0f

            hasPointChanges = hasWhiteBalance ||
                hasExposure ||
                hasTonal ||
                hasToneCurves ||
                hasHsl ||
                hasColorGrading ||
                hasVibrance ||
                hasSaturation
        }
    }

    fun compile(
        adjustments: EditAdjustments,
        workingColorSpace: WorkingColorSpace,
    ): CompiledAdjustments = CompiledAdjustments(adjustments, workingColorSpace)

    fun compile(
        adjustments: EditAdjustments,
        useDisplayP3Luminance: Boolean = false,
    ): CompiledAdjustments = CompiledAdjustments(adjustments, useDisplayP3Luminance)

    fun processRgb(
        srgbR: Float,
        srgbG: Float,
        srgbB: Float,
        compiled: CompiledAdjustments,
        outRgb: FloatArray,
    ) {
        processRgb(
            srgbR = srgbR,
            srgbG = srgbG,
            srgbB = srgbB,
            compiled = compiled,
            outRgb = outRgb,
            scratchWeights = if (compiled.hasColorGrading) FloatArray(3) else EMPTY_WEIGHTS,
        )
    }

    fun processRgb(
        srgbR: Float,
        srgbG: Float,
        srgbB: Float,
        compiled: CompiledAdjustments,
        outRgb: FloatArray,
        scratchWeights: FloatArray,
    ) {
        var r = srgbR.coerceIn(0f, 1f)
        var g = srgbG.coerceIn(0f, 1f)
        var b = srgbB.coerceIn(0f, 1f)

        if (!compiled.hasPointChanges) {
            outRgb[0] = r
            outRgb[1] = g
            outRgb[2] = b
            return
        }

        // Stages 1–3: Linear-light White Balance and Exposure
        if (compiled.hasWhiteBalance || compiled.hasExposure) {
            r = srgbToLinear(r)
            g = srgbToLinear(g)
            b = srgbToLinear(b)

            if (compiled.hasWhiteBalance) {
                r *= compiled.wbRedGain
                g *= compiled.wbGreenGain
                b *= compiled.wbBlueGain
            }
            if (compiled.hasExposure) {
                r *= compiled.exposureGain
                g *= compiled.exposureGain
                b *= compiled.exposureGain
            }

            r = linearToSrgbExtended(r)
            g = linearToSrgbExtended(g)
            b = linearToSrgbExtended(b)
        }

        // Stage 4: Perceptual tonal curve (Brightness, Highlights, Shadows, Whites, Blacks, Contrast)
        if (compiled.hasTonal) {
            val y = compiled.lumaR * r + compiled.lumaG * g + compiled.lumaB * b
            var newY = y

            if (compiled.brightnessGamma != 1f) {
                newY = if (newY <= 0f) {
                    0f
                } else if (newY <= 1f) {
                    newY.pow(compiled.brightnessGamma)
                } else {
                    newY
                }
            }

            if (compiled.highlightsNorm != 0f) {
                val wHi = smoothstep(0.45f, 0.95f, newY.coerceIn(0f, 1f))
                newY += compiled.highlightsNorm * 0.35f * wHi
            }

            if (compiled.shadowsNorm != 0f) {
                val yc = newY.coerceIn(0f, 1f)
                val wSh = (1f - smoothstep(0.05f, 0.55f, yc)) * smoothstep(0.0f, 0.04f, newY + 0.01f)
                newY += compiled.shadowsNorm * 0.32f * wSh
            }

            if (compiled.whitesNorm != 0f) {
                val wWh = smoothstep(0.65f, 1.0f, newY.coerceIn(0f, 1f))
                newY += compiled.whitesNorm * 0.28f * wWh
            }

            if (compiled.blacksNorm != 0f) {
                val wBl = 1f - smoothstep(0.0f, 0.35f, newY.coerceIn(0f, 1f))
                newY += compiled.blacksNorm * 0.22f * wBl
            }

            if (compiled.contrastNorm != 0f) {
                val yc = newY.coerceIn(0f, 1f)
                val sCurve = yc * yc * (3f - 2f * yc)
                newY = if (compiled.contrastNorm >= 0f) {
                    yc + (sCurve - yc) * (compiled.contrastNorm * 0.90f) +
                        (yc - 0.5f) * (compiled.contrastNorm * 0.20f)
                } else {
                    yc + (0.5f - yc) * (-compiled.contrastNorm * 0.65f)
                }
            }

            newY = newY.coerceIn(0f, 1f)

            if (y > 1e-4f) {
                val ratio = newY / y
                r *= ratio
                g *= ratio
                b *= ratio

                val peak = max(r, max(g, b))
                if (peak > 1f) {
                    val alpha = ((1f - newY).coerceAtLeast(0f)) / ((peak - newY).coerceAtLeast(1e-5f))
                    r = newY + (r - newY) * alpha
                    g = newY + (g - newY) * alpha
                    b = newY + (b - newY) * alpha
                }
            } else {
                val delta = newY - y
                r += delta
                g += delta
                b += delta
            }
        }

        // Stage 5: Tone Curves (Master RGB -> R/G/B)
        if (compiled.hasToneCurves) {
            val lut = compiled.curveLut
            if (lut != null && !lut.isIdentity) {
                r = ToneCurveMath.sampleLut(lut.r, r)
                g = ToneCurveMath.sampleLut(lut.g, g)
                b = ToneCurveMath.sampleLut(lut.b, b)
            }
        }

        // Stage 6: 8-band HSL Color Mixer
        if (compiled.hasHsl) {
            HslMath.applyHsl(r, g, b, compiled.hsl, outRgb)
            r = outRgb[0]
            g = outRgb[1]
            b = outRgb[2]
        }

        // Stage 6B: 3-Way Color Grading (Shadows / Midtones / Highlights + Blending / Balance)
        if (compiled.hasColorGrading) {
            ColorGradingMath.applyColorGrading(
                rIn = r,
                gIn = g,
                bIn = b,
                compiled = compiled.colorGrading,
                allowExtendedRange = false,
                outRgb = outRgb,
                scratchWeights = scratchWeights,
            )
            r = outRgb[0]
            g = outRgb[1]
            b = outRgb[2]
        }

        // Stage 7: Color adjustments (Vibrance with skin-tone protection, then Saturation)
        if (compiled.hasVibrance) {
            val luma = compiled.lumaR * r + compiled.lumaG * g + compiled.lumaB * b
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val chroma = (maxC - minC).coerceIn(0f, 1f)
            val skinWeight = smoothstep(0f, 0.25f, r - g) * smoothstep(0f, 0.25f, g - b)
            val skinFactor = if (compiled.vibranceNorm > 0f) 1f - 0.40f * skinWeight else 1f
            val vibScale = (1f + compiled.vibranceNorm * (1f - chroma) * skinFactor).coerceAtLeast(0f)
            r = luma + (r - luma) * vibScale
            g = luma + (g - luma) * vibScale
            b = luma + (b - luma) * vibScale
        }

        if (compiled.hasSaturation) {
            val luma = compiled.lumaR * r + compiled.lumaG * g + compiled.lumaB * b
            val satScale = compiled.saturationScale
            r = luma + (r - luma) * satScale
            g = luma + (g - luma) * satScale
            b = luma + (b - luma) * satScale
        }

        outRgb[0] = r.coerceIn(0f, 1f)
        outRgb[1] = g.coerceIn(0f, 1f)
        outRgb[2] = b.coerceIn(0f, 1f)
    }

    @PublishedApi
    internal val SRGB_8BIT_TO_LINEAR_LUT = FloatArray(256) { i ->
        srgbToLinear(i / 255f)
    }

    inline fun srgbByteToLinear(channel: Int): Float =
        SRGB_8BIT_TO_LINEAR_LUT[channel and 0xFF]

    fun srgbToLinear(c: Float): Float {
        if (c <= 0f) return 0f
        return if (c <= 0.04045f) {
            c / 12.92f
        } else {
            ((c + 0.055f) / 1.055f).pow(2.4f)
        }
    }

    fun linearToSrgbExtended(c: Float): Float {
        if (c <= 0f) return 0f
        return if (c <= 0.0031308f) {
            c * 12.92f
        } else {
            1.055f * c.pow(INV_2_4) - 0.055f
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private val EMPTY_WEIGHTS = FloatArray(0)
}
