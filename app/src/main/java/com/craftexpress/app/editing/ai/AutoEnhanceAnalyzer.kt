package com.craftexpress.app.editing.ai

import android.graphics.Bitmap
import androidx.core.graphics.scale
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.ui.editor.AdjustmentValueFormatter
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure, strictly non-generative scene & subject-aware image analyzer that predicts
 * editable Light & Color slider adjustments without modifying geometry, optics,
 * retouch, or masking configurations.
 */
object AutoEnhanceAnalyzer {

    const val ANALYZER_MAX_EDGE_PX: Int = 384
    private const val MIN_SUBJECT_COVERAGE: Float = 0.05f
    private const val MAX_SUBJECT_COVERAGE: Float = 0.85f

    data class AnalysisOutcome(
        val adjustments: EditAdjustments,
        val usedSubjectMask: Boolean,
        val subjectCoverage: Float,
    )

    fun analyzeBitmap(
        bitmap: Bitmap,
        baseAdjustments: EditAdjustments,
        subjectMask: SoftMaskBuffer? = null,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        strengthPercent: Float = 100f,
    ): AnalysisOutcome {
        val (scaledW, scaledH) = SoftMaskBuffer.computeBoundedDimensions(
            bitmap.width,
            bitmap.height,
            maxEdge = ANALYZER_MAX_EDGE_PX,
        )
        val scaledBitmap = if (bitmap.width == scaledW && bitmap.height == scaledH) {
            bitmap
        } else {
            bitmap.scale(scaledW, scaledH)
        }
        val pixels = IntArray(scaledW * scaledH)
        try {
            AndroidColorSpaceBridge.withNativePixelAccess(scaledBitmap) {
                scaledBitmap.getPixels(pixels, 0, scaledW, 0, 0, scaledW, scaledH)
            }
        } finally {
            if (scaledBitmap !== bitmap && !scaledBitmap.isRecycled) {
                scaledBitmap.recycle()
            }
        }
        return analyzePixels(
            pixels = pixels,
            width = scaledW,
            height = scaledH,
            baseAdjustments = baseAdjustments,
            subjectMask = subjectMask,
            workingColorSpace = workingColorSpace,
            strengthPercent = strengthPercent,
        )
    }

    fun analyzePixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        baseAdjustments: EditAdjustments,
        subjectMask: SoftMaskBuffer? = null,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        strengthPercent: Float = 100f,
    ): AnalysisOutcome {
        val validBase = baseAdjustments.validated()
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return AnalysisOutcome(validBase, usedSubjectMask = false, subjectCoverage = 0f)
        }

        val strength = (if (strengthPercent.isFinite()) strengthPercent else 100f)
            .coerceIn(0f, 100f) / 100f
        if (strength <= 0f) {
            return AnalysisOutcome(validBase, usedSubjectMask = false, subjectCoverage = 0f)
        }

        val total = width * height
        val hist = IntArray(256)
        val lrWeight = workingColorSpace.lumaR
        val lgWeight = workingColorSpace.lumaG
        val lbWeight = workingColorSpace.lumaB

        val coverage = subjectMask?.coverage() ?: 0f
        val useSubject = subjectMask != null &&
            coverage in MIN_SUBJECT_COVERAGE..MAX_SUBJECT_COVERAGE

        var globalLumaSum = 0.0
        var subjectLumaSum = 0.0
        var subjectWeightSum = 0.0
        var bgLumaSum = 0.0
        var bgWeightSum = 0.0

        var neutralR = 0.0
        var neutralG = 0.0
        var neutralB = 0.0
        var neutralWeight = 0.0

        var satSum = 0.0
        var skinCount = 0

        val maxX = (width - 1).coerceAtLeast(1).toFloat()
        val maxY = (height - 1).coerceAtLeast(1).toFloat()

        for (y in 0 until height) {
            val ny = y / maxY
            val rowOff = y * width
            for (x in 0 until width) {
                val argb = pixels[rowOff + x]
                val r = ((argb ushr 16) and 0xFF) / 255f
                val g = ((argb ushr 8) and 0xFF) / 255f
                val b = (argb and 0xFF) / 255f

                val yLuma = (lrWeight * r + lgWeight * g + lbWeight * b).coerceIn(0f, 1f)
                hist[(yLuma * 255f).roundToInt().coerceIn(0, 255)]++
                globalLumaSum += yLuma

                if (useSubject) {
                    val m = subjectMask!!.sampleBilinear(x / maxX, ny)
                    subjectLumaSum += yLuma * m
                    subjectWeightSum += m
                    val invM = 1f - m
                    bgLumaSum += yLuma * invM
                    bgWeightSum += invM
                }

                val cMax = max(r, max(g, b))
                val cMin = min(r, min(g, b))
                val chroma = cMax - cMin
                val sat = if (cMax > 1e-4f) chroma / cMax else 0f
                satSum += sat

                // Simple skin-tone heuristic so vibrant boosts stay flattering on portraits.
                if (r > 0.32f && r > g * 1.08f && g > b * 1.05f && (r - b) > 0.08f && sat in 0.14f..0.68f) {
                    skinCount++
                }

                // Neutral-anchor weight favors mid-tone weakly chromatic pixels for WB estimation.
                if (yLuma in 0.08f..0.92f && sat < 0.65f) {
                    val w = (1f - sat / 0.65f) * (1f - kotlin.math.abs(yLuma - 0.5f) * 1.1f).coerceAtLeast(0.15f)
                    neutralR += r * w
                    neutralG += g * w
                    neutralB += b * w
                    neutralWeight += w
                }
            }
        }

        val p02 = percentileFromHistogram(hist, total, 0.02f)
        val p10 = percentileFromHistogram(hist, total, 0.10f)
        val p50 = percentileFromHistogram(hist, total, 0.50f)
        val p90 = percentileFromHistogram(hist, total, 0.90f)
        val p98 = percentileFromHistogram(hist, total, 0.98f)

        val globalMean = (globalLumaSum / total).toFloat()
        val subjectMean = if (useSubject && subjectWeightSum > 10.0) {
            (subjectLumaSum / subjectWeightSum).toFloat()
        } else {
            globalMean
        }
        val bgMean = if (useSubject && bgWeightSum > 10.0) {
            (bgLumaSum / bgWeightSum).toFloat()
        } else {
            globalMean
        }

        val effectiveMean = if (useSubject) {
            subjectMean * 0.65f + globalMean * 0.35f
        } else {
            globalMean
        }
        val isBacklit = useSubject && subjectMean < 0.38f && (bgMean - subjectMean) > 0.16f

        // 1. Exposure with highlight clipping guard and bright-outdoor ceiling
        val isBrightOutdoor = p98 > 0.90f && p50 > 0.56f
        val targetMid = 0.46f
        var rawExposure = if (effectiveMean in 0.03f..0.38f && !isBrightOutdoor) {
            (ln(targetMid / effectiveMean) / ln(2f)) * 0.62f
        } else if (p50 > 0.62f || (p98 > 0.94f && p90 > 0.78f)) {
            -((p50 - 0.50f).coerceAtLeast(0f) * 1.95f + ((p90 - 0.76f).coerceAtLeast(0f) * 1.15f))
        } else {
            0f
        }
        // Restrict positive EV lift if global p98 highlights are already close to clipping
        if (rawExposure > 0f && p98 > 0.80f) {
            val headroomScale = ((0.96f - p98) / 0.16f).coerceIn(0.10f, 1f)
            rawExposure *= headroomScale
        }
        if (isBrightOutdoor) {
            rawExposure = min(rawExposure, 0f)
        }
        val targetExposure = rawExposure.coerceIn(-1.4f, 1.4f)

        // 2. Highlights & Shadows
        var targetHighlights = 0f
        if (p98 > 0.86f || isBacklit || isBrightOutdoor) {
            val hiExcess = ((p98 - 0.82f) / 0.18f).coerceIn(0f, 1f)
            targetHighlights = -(hiExcess * 48f + if (isBacklit) 18f else 0f)
            if (isBrightOutdoor) {
                targetHighlights = min(targetHighlights, -24f)
            }
        } else if (p98 < 0.72f && targetExposure >= 0f) {
            targetHighlights = ((0.72f - p98) * 35f).coerceIn(0f, 18f)
        }

        var targetShadows = 0f
        if (isBacklit) {
            targetShadows = (32f + (0.40f - subjectMean).coerceAtLeast(0f) * 90f).coerceIn(18f, 65f)
        } else if (p10 < 0.14f || (useSubject && subjectMean < 0.35f)) {
            val shadowDeficit = ((0.18f - p10).coerceAtLeast(0f) * 180f) +
                if (useSubject && subjectMean < 0.35f) (0.35f - subjectMean) * 60f else 0f
            targetShadows = shadowDeficit.coerceIn(0f, 52f)
        }

        // 3. Contrast, Whites, Blacks
        val dynamicRange = (p90 - p10).coerceIn(0f, 1f)
        val targetContrast = when {
            isBrightOutdoor && dynamicRange > 0.65f -> -4f
            dynamicRange < 0.56f -> ((0.56f - dynamicRange) * 70f).coerceIn(4f, 22f)
            dynamicRange > 0.84f && isBacklit -> -10f
            else -> 4f
        }

        val targetBlacks = when {
            p02 > 0.08f -> -((p02 - 0.06f) * 180f).coerceIn(4f, 28f)
            p02 < 0.015f && p10 < 0.06f -> 10f
            else -> 0f
        }

        val targetWhites = when {
            p98 < 0.85f && targetExposure <= 0.35f -> ((0.88f - p98) * 85f).coerceIn(0f, 28f)
            p98 > 0.97f && targetExposure >= 0f -> -16f
            else -> 0f
        }

        // 4. White balance (neutral-anchor gray world)
        var targetTemp = 0f
        var targetTint = 0f
        if (neutralWeight > 12.0) {
            val mR = (neutralR / neutralWeight).toFloat()
            val mG = (neutralG / neutralWeight).toFloat()
            val mB = (neutralB / neutralWeight).toFloat()
            val mL = ((mR + mG + mB) / 3f).coerceAtLeast(1e-3f)
            // Blue cast (mB > mR) -> warm up (+Temp); Yellow cast (mR > mB) -> cool down (-Temp)
            val blueVsRed = (mB - mR) / mL
            if (kotlin.math.abs(blueVsRed) > 0.06f) {
                targetTemp = (blueVsRed * 52f).coerceIn(-35f, 35f)
            }
            val greenVsMagenta = (mG - (mR + mB) * 0.5f) / mL
            if (kotlin.math.abs(greenVsMagenta) > 0.06f) {
                targetTint = (greenVsMagenta * 40f).coerceIn(-25f, 25f)
            }
        }

        // 5. Vibrance & Skin-Safe Saturation
        val meanSat = (satSum / total).toFloat()
        val skinFraction = skinCount.toFloat() / total.toFloat()
        val hasPortraitSkin = skinFraction > 0.08f
        val targetVibrance = when {
            hasPortraitSkin && meanSat > 0.36f -> 2f
            hasPortraitSkin -> ((0.30f - meanSat) * 45f).coerceIn(0f, 10f)
            meanSat < 0.28f -> ((0.32f - meanSat) * 75f).coerceIn(6f, 24f)
            meanSat > 0.62f -> -12f
            else -> 8f
        }
        val targetSaturation = when {
            hasPortraitSkin && meanSat > 0.36f -> -4f
            skinFraction > 0.08f -> 0f
            meanSat < 0.22f -> 8f
            else -> 0f
        }

        val target = EditAdjustments(
            exposure = targetExposure,
            contrast = targetContrast,
            highlights = targetHighlights,
            shadows = targetShadows,
            whites = targetWhites,
            blacks = targetBlacks,
            temperature = targetTemp,
            tint = targetTint,
            saturation = targetSaturation,
            vibrance = targetVibrance,
        )
        val next = interpolate(
            preAuto = validBase,
            autoTarget = target,
            strengthPercent = strength * 100f,
        )

        return AnalysisOutcome(
            adjustments = next,
            usedSubjectMask = useSubject,
            subjectCoverage = coverage,
        )
    }

    /**
     * Smoothly interpolates Light & Color parameters from [preAuto] toward the full [autoTarget]
     * using [strengthPercent] in `0f..100f`, leaving geometry, curves, HSL, grading, detail,
     * effects, optics, retouch, faceReshape, and masking completely intact.
     */
    fun interpolate(
        preAuto: EditAdjustments,
        autoTarget: EditAdjustments,
        strengthPercent: Float,
    ): EditAdjustments {
        val validBase = preAuto.validated()
        val validTarget = autoTarget.validated()
        val t = (if (strengthPercent.isFinite()) strengthPercent else 100f)
            .coerceIn(0f, 100f) / 100f
        if (t <= 0f) return validBase
        return validBase.copy(
            exposure = quantizeAndLerp(validBase.exposure, validTarget.exposure, t, AdjustmentParameter.EXPOSURE),
            contrast = quantizeAndLerp(validBase.contrast, validTarget.contrast, t, AdjustmentParameter.CONTRAST),
            highlights = quantizeAndLerp(validBase.highlights, validTarget.highlights, t, AdjustmentParameter.HIGHLIGHTS),
            shadows = quantizeAndLerp(validBase.shadows, validTarget.shadows, t, AdjustmentParameter.SHADOWS),
            whites = quantizeAndLerp(validBase.whites, validTarget.whites, t, AdjustmentParameter.WHITES),
            blacks = quantizeAndLerp(validBase.blacks, validTarget.blacks, t, AdjustmentParameter.BLACKS),
            temperature = quantizeAndLerp(validBase.temperature, validTarget.temperature, t, AdjustmentParameter.TEMPERATURE),
            tint = quantizeAndLerp(validBase.tint, validTarget.tint, t, AdjustmentParameter.TINT),
            saturation = quantizeAndLerp(validBase.saturation, validTarget.saturation, t, AdjustmentParameter.SATURATION),
            vibrance = quantizeAndLerp(validBase.vibrance, validTarget.vibrance, t, AdjustmentParameter.VIBRANCE),
        ).validated()
    }

    private fun quantizeAndLerp(
        base: Float,
        target: Float,
        strength: Float,
        parameter: AdjustmentParameter,
    ): Float {
        val blended = base + (target - base) * strength
        return AdjustmentValueFormatter.quantizeSliderValue(parameter, blended)
    }

    private fun percentileFromHistogram(
        hist: IntArray,
        total: Int,
        fraction: Float,
    ): Float {
        val targetCount = (total * fraction.coerceIn(0f, 1f)).roundToInt().coerceIn(0, total)
        var acc = 0
        for (i in 0 until 256) {
            acc += hist[i]
            if (acc >= targetCount) {
                return i / 255f
            }
        }
        return 1f
    }
}
