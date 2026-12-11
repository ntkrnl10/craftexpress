package com.craftexpress.app.editing.vision

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.pipeline.AdjustmentMath
import com.craftexpress.app.editing.pipeline.OutputQuantizer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 32-bit linear-light color-grading and tone-mapping processor for Harmonix™ VISION:
 * 1. Optical Halation (bounded separable Gaussian highlight bleed)
 * 2. Offline OkLab Reference Color Match (Reinhard mean/std-dev transfer)
 * 3. AgX / Filmic Tone Mapping + Highlight Roll-Off
 * 4. Deterministic Look Profiles (`CINE_WARM`, `COOL_TEAL`, `CHROME_VIVID`, `SILVER_BW`)
 */
object HarmonixVisionProcessor {

    const val MAX_HALATION_KERNEL_RADIUS = 24
    private const val INV_255 = 1f / 255f

    // AgX inset matrix (normalized row sums = 1.0) to desaturate extreme primaries before tone mapping
    private val AGX_INSET_MATRIX = floatArrayOf(
        0.84236415f, 0.07842290f, 0.07921294f,
        0.04232981f, 0.87850113f, 0.07916906f,
        0.04237768f, 0.07843735f, 0.87918497f,
    )

    private val AGX_OUTSET_MATRIX = invert3x3(AGX_INSET_MATRIX)

    private val AGX_MIN_EV = -12.47393f
    private val AGX_SIGMOID_ZERO = rawAgxPolynomial(0f)
    private val AGX_SIGMOID_SPAN = (rawAgxPolynomial(1f) - AGX_SIGMOID_ZERO).coerceAtLeast(1e-5f)

    fun computeHalationSigma(
        vision: HarmonixVisionAdjustments,
        resolutionScale: Float,
    ): Float {
        val valid = vision.validated()
        if (!valid.hasHalation) return 0f
        val normRadius = ((valid.halationRadius - HarmonixVisionAdjustments.MIN_HALATION_RADIUS) /
            (HarmonixVisionAdjustments.MAX_HALATION_RADIUS - HarmonixVisionAdjustments.MIN_HALATION_RADIUS))
            .coerceIn(0f, 1f)
        val clampedScale = resolutionScale.coerceIn(0.5f, 2.5f)
        return (1.2f + normRadius * 4.8f) * clampedScale
    }

    fun computeHalationKernelRadius(
        vision: HarmonixVisionAdjustments,
        resolutionScale: Float,
    ): Int {
        val valid = vision.validated()
        if (!valid.hasHalation) return 0
        val sigma = computeHalationSigma(valid, resolutionScale)
        return ceil(2.2f * sigma).toInt().coerceIn(2, MAX_HALATION_KERNEL_RADIUS)
    }

    fun computeHaloRows(
        vision: HarmonixVisionAdjustments,
        resolutionScale: Float,
    ): Int = computeHalationKernelRadius(vision, resolutionScale)

    /**
     * Applies Harmonix™ VISION directly to an ARGB_8888 buffer.
     * Guarantees a strict bit-exact copy when [vision] has no active processing.
     */
    fun applyToArgbPixels(
        source: IntArray,
        destination: IntArray,
        width: Int,
        height: Int,
        vision: HarmonixVisionAdjustments,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        resolutionScale: Float = 1.0f,
        quantizationMode: OutputQuantizer.QuantizationMode = OutputQuantizer.DEFAULT_MODE,
    ) {
        if (width <= 0 || height <= 0) return
        val total = width * height
        require(source.size >= total && destination.size >= total) {
            "Buffers too small for $width x $height"
        }
        val valid = vision.validated()
        if (!valid.hasActiveProcessing) {
            if (source !== destination) {
                System.arraycopy(source, 0, destination, 0, total)
            }
            return
        }

        val sourceStats = if (valid.hasReferenceMatch) {
            ReferenceColorMatchAnalyzer.extractStatsFromArgbPixels(source, total)
        } else {
            null
        }

        val srcRgb = FloatArray(total * 3)
        val dstRgb = FloatArray(total * 3)
        for (i in 0 until total) {
            val argb = source[i]
            val base = i * 3
            srcRgb[base] = ((argb ushr 16) and 0xFF) * INV_255
            srcRgb[base + 1] = ((argb ushr 8) and 0xFF) * INV_255
            srcRgb[base + 2] = (argb and 0xFF) * INV_255
        }

        applyVisionRows(
            srcRgb = srcRgb,
            dstRgb = dstRgb,
            width = width,
            readRows = height,
            interiorStartRow = 0,
            interiorRows = height,
            vision = valid,
            workingColorSpace = workingColorSpace,
            resolutionScale = resolutionScale,
            sourceStats = sourceStats,
        )

        val applyDither = quantizationMode == OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC
        for (i in 0 until total) {
            val a = source[i] and -0x1000000
            val base = i * 3
            val dither = if (applyDither) OutputQuantizer.tpdfOffset(i) else 0f
            val rOut = OutputQuantizer.quantizeChannel(dstRgb[base], dither)
            val gOut = OutputQuantizer.quantizeChannel(dstRgb[base + 1], dither)
            val bOut = OutputQuantizer.quantizeChannel(dstRgb[base + 2], dither)
            destination[i] = a or (rOut shl 16) or (gOut shl 8) or bOut
        }
    }

    /**
     * Strip-safe row processor reading from [srcRgb] (`width * readRows * 3`) and writing processed
     * sRGB pixels for `[interiorStartRow, interiorStartRow + interiorRows)` into [dstRgb].
     */
    fun applyVisionRows(
        srcRgb: FloatArray,
        dstRgb: FloatArray,
        width: Int,
        readRows: Int,
        interiorStartRow: Int,
        interiorRows: Int,
        vision: HarmonixVisionAdjustments,
        workingColorSpace: WorkingColorSpace,
        resolutionScale: Float,
        sourceStats: ReferenceColorStats? = null,
        excessRowScratch: FloatArray? = null,
        halationHorizScratch: FloatArray? = null,
        customLut: CubeLut? = null,
    ) {
        if (width <= 0 || readRows <= 0 || interiorRows <= 0) return
        val safeStart = interiorStartRow.coerceIn(0, readRows)
        val safeEnd = (interiorStartRow + interiorRows).coerceIn(safeStart, readRows)
        if (safeStart >= safeEnd) return

        val valid = vision.validated()
        if (!valid.hasActiveProcessing) {
            if (srcRgb !== dstRgb) {
                val startFloat = safeStart * width * 3
                val countFloat = (safeEnd - safeStart) * width * 3
                System.arraycopy(srcRgb, startFloat, dstRgb, startFloat, countFloat)
            }
            return
        }

        val lumaR = workingColorSpace.lumaR
        val lumaG = workingColorSpace.lumaG
        val lumaB = workingColorSpace.lumaB

        // Precompute bounded separable Gaussian halation map over [safeStart, safeEnd)
        val halationRadius = if (valid.hasHalation) computeHalationKernelRadius(valid, resolutionScale) else 0
        val halationWinStart = if (halationRadius > 0) max(0, safeStart - halationRadius) else safeStart
        val halationWinEnd = if (halationRadius > 0) min(readRows, safeEnd + halationRadius) else safeStart
        val halationKernel: FloatArray?
        val halationHoriz: FloatArray?
        val halationGain = (valid.halationIntensity / 100f) * 0.85f

        if (halationRadius > 0 && halationGain > 0f) {
            val sigma = computeHalationSigma(valid, resolutionScale)
            val kernel = buildGaussianKernel(halationRadius, sigma)
            val winRows = halationWinEnd - halationWinStart
            val neededHoriz = winRows * width
            val horiz = if (halationHorizScratch != null && halationHorizScratch.size >= neededHoriz) {
                halationHorizScratch
            } else {
                FloatArray(neededHoriz)
            }
            val excessRow = if (excessRowScratch != null && excessRowScratch.size >= width) {
                excessRowScratch
            } else {
                FloatArray(width)
            }
            val threshold = valid.halationThreshold
            val invDenom = 1f / (1f - threshold).coerceAtLeast(0.02f)

            for (rowOffset in 0 until winRows) {
                val sy = halationWinStart + rowOffset
                val rowBase = sy * width * 3
                for (x in 0 until width) {
                    val idx = rowBase + x * 3
                    val linR = AdjustmentMath.srgbToLinear(srcRgb[idx].coerceIn(0f, 1f))
                    val linG = AdjustmentMath.srgbToLinear(srcRgb[idx + 1].coerceIn(0f, 1f))
                    val linB = AdjustmentMath.srgbToLinear(srcRgb[idx + 2].coerceIn(0f, 1f))
                    val luma = lumaR * linR + lumaG * linG + lumaB * linB
                    excessRow[x] = if (luma > threshold) {
                        ((luma - threshold) * invDenom).coerceIn(0f, 4f)
                    } else {
                        0f
                    }
                }
                val dstHorizOffset = rowOffset * width
                for (x in 0 until width) {
                    var sum = 0f
                    for (k in -halationRadius..halationRadius) {
                        val sx = (x + k).coerceIn(0, width - 1)
                        sum += excessRow[sx] * kernel[k + halationRadius]
                    }
                    horiz[dstHorizOffset + x] = sum
                }
            }
            halationKernel = kernel
            halationHoriz = horiz
        } else {
            halationKernel = null
            halationHoriz = null
        }

        val applyRefMatch = valid.hasReferenceMatch && sourceStats != null
        val targetStats = valid.referenceMatch
        val refStrength = valid.referenceMatchStrength / 100f
        val scaleL: Float
        val scaleA: Float
        val scaleB: Float
        if (applyRefMatch && targetStats != null && sourceStats != null) {
            scaleL = (targetStats.stdL / sourceStats.stdL.coerceAtLeast(0.02f)).coerceIn(0.45f, 2.0f)
            scaleA = (targetStats.stdA / sourceStats.stdA.coerceAtLeast(0.015f)).coerceIn(0.40f, 2.2f)
            scaleB = (targetStats.stdB / sourceStats.stdB.coerceAtLeast(0.015f)).coerceIn(0.40f, 2.2f)
        } else {
            scaleL = 1f
            scaleA = 1f
            scaleB = 1f
        }

        val labScratch = FloatArray(3)
        val linScratch = FloatArray(3)
        val toneOutScratch = FloatArray(3)
        val lookOutScratch = FloatArray(3)
        val lookStrength = valid.lookStrength / 100f
        val activeLut = customLut ?: if (valid.hasCustomLut) CubeLutRegistry.resolve(valid.customLutId) else null
        val lutStrength = valid.customLutStrength / 100f

        for (y in safeStart until safeEnd) {
            val rowPixelOffset = y * width
            for (x in 0 until width) {
                val base = (rowPixelOffset + x) * 3
                var r = AdjustmentMath.srgbToLinear(srcRgb[base].coerceIn(0f, 1f))
                var g = AdjustmentMath.srgbToLinear(srcRgb[base + 1].coerceIn(0f, 1f))
                var b = AdjustmentMath.srgbToLinear(srcRgb[base + 2].coerceIn(0f, 1f))

                // 1. Optical Halation (screen-blended red/warm-orange highlight bleed in linear light)
                if (halationKernel != null && halationHoriz != null) {
                    var haloVal = 0f
                    for (k in -halationRadius..halationRadius) {
                        val sy = (y + k).coerceIn(halationWinStart, halationWinEnd - 1)
                        val hIdx = (sy - halationWinStart) * width + x
                        haloVal += halationHoriz[hIdx] * halationKernel[k + halationRadius]
                    }
                    if (haloVal > 1e-6f) {
                        val haloR = (haloVal * 1.00f * halationGain).coerceIn(0f, 1.5f)
                        val haloG = (haloVal * 0.22f * halationGain).coerceIn(0f, 1.5f)
                        val haloB = (haloVal * 0.04f * halationGain).coerceIn(0f, 1.5f)
                        r += haloR * (1f - r.coerceIn(0f, 1f))
                        g += haloG * (1f - g.coerceIn(0f, 1f))
                        b += haloB * (1f - b.coerceIn(0f, 1f))
                    }
                }

                // 2. Offline OkLab Reference Color Match
                if (applyRefMatch && targetStats != null && sourceStats != null) {
                    ReferenceColorMatchAnalyzer.linearRgbToOklab(r, g, b, labScratch)
                    val matchedL = ((labScratch[0] - sourceStats.meanL) * scaleL + targetStats.meanL)
                        .coerceIn(0f, 1f)
                    val matchedA = ((labScratch[1] - sourceStats.meanA) * scaleA + targetStats.meanA)
                        .coerceIn(-0.35f, 0.35f)
                    val matchedB = ((labScratch[2] - sourceStats.meanB) * scaleB + targetStats.meanB)
                        .coerceIn(-0.35f, 0.35f)

                    val outL = labScratch[0] + (matchedL - labScratch[0]) * refStrength
                    val outA = labScratch[1] + (matchedA - labScratch[1]) * refStrength
                    val outB = labScratch[2] + (matchedB - labScratch[2]) * refStrength

                    ReferenceColorMatchAnalyzer.oklabToLinearRgb(outL, outA, outB, linScratch)
                    r = linScratch[0]
                    g = linScratch[1]
                    b = linScratch[2]
                }

                // 3. AgX / Filmic Tone Mapping & Highlight Roll-Off
                if (valid.hasToneMapping) {
                    applyToneMappingLinear(
                        rIn = r,
                        gIn = g,
                        bIn = b,
                        toneMapper = valid.toneMapper,
                        highlightRollOff = valid.highlightRollOff,
                        outLinearRgb = toneOutScratch,
                    )
                    r = toneOutScratch[0]
                    g = toneOutScratch[1]
                    b = toneOutScratch[2]
                }

                // Convert to display sRGB [0..1]
                var sR = AdjustmentMath.linearToSrgbExtended(r.coerceAtLeast(0f)).coerceIn(0f, 1f)
                var sG = AdjustmentMath.linearToSrgbExtended(g.coerceAtLeast(0f)).coerceIn(0f, 1f)
                var sB = AdjustmentMath.linearToSrgbExtended(b.coerceAtLeast(0f)).coerceIn(0f, 1f)

                // 4. Deterministic Look Profiles
                if (valid.hasLookProfile) {
                    applyLookProfileSrgb(
                        rIn = sR,
                        gIn = sG,
                        bIn = sB,
                        profile = valid.lookProfile,
                        strength = lookStrength,
                        lumaR = lumaR,
                        lumaG = lumaG,
                        lumaB = lumaB,
                        outSrgb = lookOutScratch,
                    )
                    sR = lookOutScratch[0]
                    sG = lookOutScratch[1]
                    sB = lookOutScratch[2]
                }

                // 5. Imported 3D LUT (.cube) in-place trilinear interpolation
                if (activeLut != null && lutStrength > 0f) {
                    activeLut.sampleTrilinear(sR, sG, sB, lutStrength, lookOutScratch)
                    sR = lookOutScratch[0]
                    sG = lookOutScratch[1]
                    sB = lookOutScratch[2]
                }

                dstRgb[base] = sR
                dstRgb[base + 1] = sG
                dstRgb[base + 2] = sB
            }
        }
    }

    /**
     * Pure linear-light AgX / Filmic tone mapper + smooth highlight shoulder compression.
     * Inputs are unbounded non-negative linear RGB values; outputs are smoothly compressed linear RGB in `[0..1]`.
     */
    fun applyToneMappingLinear(
        rIn: Float,
        gIn: Float,
        bIn: Float,
        toneMapper: VisionToneMapper,
        highlightRollOff: Float,
        outLinearRgb: FloatArray,
    ) {
        val r = rIn.coerceAtLeast(0f)
        val g = gIn.coerceAtLeast(0f)
        val b = bIn.coerceAtLeast(0f)
        val rollNorm = (highlightRollOff / 100f).coerceIn(0f, 1f)

        if (toneMapper == VisionToneMapper.NONE) {
            if (rollNorm <= 0f) {
                outLinearRgb[0] = r
                outLinearRgb[1] = g
                outLinearRgb[2] = b
                return
            }
            val knee = 0.72f - 0.37f * rollNorm
            val headroom = (1f - knee).coerceAtLeast(0.05f)
            outLinearRgb[0] = compressShoulderLinear(r, knee, headroom)
            outLinearRgb[1] = compressShoulderLinear(g, knee, headroom)
            outLinearRgb[2] = compressShoulderLinear(b, knee, headroom)
            return
        }

        val insetMix = if (toneMapper == VisionToneMapper.FILMIC_SOFT) 0.65f else 1.0f
        val inR = AGX_INSET_MATRIX[0] * r + AGX_INSET_MATRIX[1] * g + AGX_INSET_MATRIX[2] * b
        val inG = AGX_INSET_MATRIX[3] * r + AGX_INSET_MATRIX[4] * g + AGX_INSET_MATRIX[5] * b
        val inB = AGX_INSET_MATRIX[6] * r + AGX_INSET_MATRIX[7] * g + AGX_INSET_MATRIX[8] * b

        val mR = r + (inR - r) * insetMix
        val mG = g + (inG - g) * insetMix
        val mB = b + (inB - b) * insetMix

        val baseMaxEv = if (toneMapper == VisionToneMapper.FILMIC_SOFT) 4.4f else 4.0f
        val maxEv = baseMaxEv + 2.5f * rollNorm
        val evSpan = (maxEv - AGX_MIN_EV).coerceAtLeast(1f)

        var cR = agxLogAndSigmoid(mR, evSpan)
        var cG = agxLogAndSigmoid(mG, evSpan)
        var cB = agxLogAndSigmoid(mB, evSpan)

        when (toneMapper) {
            VisionToneMapper.AGX_NEUTRAL -> Unit
            VisionToneMapper.AGX_PUNCH -> {
                cR = cR.pow(1.18f)
                cG = cG.pow(1.18f)
                cB = cB.pow(1.18f)
                val luma = 0.2126f * cR + 0.7152f * cG + 0.0722f * cB
                val satBoost = 1.15f
                cR = (luma + (cR - luma) * satBoost).coerceIn(0f, 1f)
                cG = (luma + (cG - luma) * satBoost).coerceIn(0f, 1f)
                cB = (luma + (cB - luma) * satBoost).coerceIn(0f, 1f)
            }
            VisionToneMapper.FILMIC_SOFT -> {
                cR = (0.022f + cR.pow(0.92f) * 0.945f).coerceIn(0f, 1f)
                cG = (0.022f + cG.pow(0.92f) * 0.945f).coerceIn(0f, 1f)
                cB = (0.022f + cB.pow(0.92f) * 0.945f).coerceIn(0f, 1f)
            }
            VisionToneMapper.NONE -> Unit
        }

        val outSetR = AGX_OUTSET_MATRIX[0] * cR + AGX_OUTSET_MATRIX[1] * cG + AGX_OUTSET_MATRIX[2] * cB
        val outSetG = AGX_OUTSET_MATRIX[3] * cR + AGX_OUTSET_MATRIX[4] * cG + AGX_OUTSET_MATRIX[5] * cB
        val outSetB = AGX_OUTSET_MATRIX[6] * cR + AGX_OUTSET_MATRIX[7] * cG + AGX_OUTSET_MATRIX[8] * cB

        val srgbR = (cR + (outSetR - cR) * insetMix).coerceIn(0f, 1f)
        val srgbG = (cG + (outSetG - cG) * insetMix).coerceIn(0f, 1f)
        val srgbB = (cB + (outSetB - cB) * insetMix).coerceIn(0f, 1f)

        outLinearRgb[0] = AdjustmentMath.srgbToLinear(srgbR)
        outLinearRgb[1] = AdjustmentMath.srgbToLinear(srgbG)
        outLinearRgb[2] = AdjustmentMath.srgbToLinear(srgbB)
    }

    /**
     * Deterministic, lightweight sRGB Look Profiles blended smoothly by [strength] (`0f..1f`).
     */
    fun applyLookProfileSrgb(
        rIn: Float,
        gIn: Float,
        bIn: Float,
        profile: VisionLookProfile,
        strength: Float,
        lumaR: Float = WorkingColorSpace.SRGB.lumaR,
        lumaG: Float = WorkingColorSpace.SRGB.lumaG,
        lumaB: Float = WorkingColorSpace.SRGB.lumaB,
        outSrgb: FloatArray,
    ) {
        val r = rIn.coerceIn(0f, 1f)
        val g = gIn.coerceIn(0f, 1f)
        val b = bIn.coerceIn(0f, 1f)
        val t = strength.coerceIn(0f, 1f)
        if (profile == VisionLookProfile.NONE || t <= 0f) {
            outSrgb[0] = r
            outSrgb[1] = g
            outSrgb[2] = b
            return
        }

        var pr: Float
        var pg: Float
        var pb: Float
        val luma = (lumaR * r + lumaG * g + lumaB * b).coerceIn(0f, 1f)

        when (profile) {
            VisionLookProfile.NONE -> {
                pr = r
                pg = g
                pb = b
            }
            VisionLookProfile.CINE_WARM -> {
                // Warm golden highlights, subtly muted deep teal/amber shadows, gentle S-curve
                pr = 1.04f * r + 0.03f * g - 0.02f * b
                pg = 0.01f * r + 1.00f * g - 0.01f * b
                pb = -0.02f * r + 0.03f * g + 0.91f * b
                val shW = (1f - luma).pow(1.6f)
                val hiW = luma.pow(1.4f)
                pr += hiW * 0.055f - shW * 0.015f
                pg += hiW * 0.022f + shW * 0.008f
                pb += shW * 0.026f - hiW * 0.040f
                val curve = luma * luma * (3f - 2f * luma)
                val lumaShift = (curve - luma) * 0.22f
                pr += lumaShift
                pg += lumaShift
                pb += lumaShift
            }
            VisionLookProfile.COOL_TEAL -> {
                // Cool cyan-teal shadows & crisp neutral-warm skin/highlights
                pr = 0.94f * r + 0.02f * g + 0.01f * b
                pg = 0.01f * r + 1.01f * g + 0.02f * b
                pb = -0.02f * r + 0.05f * g + 1.05f * b
                val invLuma = (1f - luma).coerceAtLeast(0f)
                val shW = invLuma * sqrt(invLuma)
                val hiW = luma * sqrt(luma)
                pr += hiW * 0.028f - shW * 0.045f
                pg += shW * 0.020f
                pb += shW * 0.050f - hiW * 0.018f
            }
            VisionLookProfile.CHROME_VIVID -> {
                // Slide-film inspired micro-contrast + rich selective saturation
                val curve = luma * luma * (3f - 2f * luma)
                val lumaDelta = (curve - luma) * 0.34f
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val chroma = maxC - minC
                val satScale = 1.24f - 0.14f * chroma
                pr = luma + (r - luma) * satScale + lumaDelta + 0.015f * r
                pg = luma + (g - luma) * satScale + lumaDelta
                pb = luma + (b - luma) * satScale + lumaDelta + 0.012f * b
            }
            VisionLookProfile.SILVER_BW -> {
                // Red-filtered panchromatic silver-gelatin response with rich S-contrast
                val bwRaw = (0.34f * r + 0.56f * g + 0.10f * b).coerceIn(0f, 1f)
                val sCurve = bwRaw * bwRaw * (3f - 2f * bwRaw)
                val silver = (bwRaw + (sCurve - bwRaw) * 0.42f).coerceIn(0f, 1f)
                // Subtle cool-selenium split in deep shadows & crisp paper white
                pr = silver - (1f - silver) * 0.008f
                pg = silver
                pb = silver + (1f - silver) * 0.010f
            }
        }

        pr = pr.coerceIn(0f, 1f)
        pg = pg.coerceIn(0f, 1f)
        pb = pb.coerceIn(0f, 1f)

        outSrgb[0] = (r + (pr - r) * t).coerceIn(0f, 1f)
        outSrgb[1] = (g + (pg - g) * t).coerceIn(0f, 1f)
        outSrgb[2] = (b + (pb - b) * t).coerceIn(0f, 1f)
    }

    private fun compressShoulderLinear(v: Float, knee: Float, headroom: Float): Float {
        if (v <= knee) return v
        val excess = v - knee
        return (knee + excess / (1f + excess / headroom)).coerceIn(0f, 1f)
    }

    private fun agxLogAndSigmoid(linearVal: Float, evSpan: Float): Float {
        if (linearVal <= 0f) return 0f
        val ev = log2(max(linearVal, 1e-6f))
        val x = ((ev - AGX_MIN_EV) / evSpan).coerceIn(0f, 1f)
        val poly = rawAgxPolynomial(x)
        return ((poly - AGX_SIGMOID_ZERO) / AGX_SIGMOID_SPAN).coerceIn(0f, 1f)
    }

    private fun rawAgxPolynomial(x: Float): Float {
        val x2 = x * x
        val x4 = x2 * x2
        return 15.5f * x4 * x2 -
            40.14f * x4 * x +
            31.96f * x4 -
            6.868f * x2 * x +
            0.4298f * x2 +
            0.1191f * x -
            0.00232f
    }

    private fun buildGaussianKernel(radius: Int, sigma: Float): FloatArray {
        val size = radius * 2 + 1
        val kernel = FloatArray(size)
        val denom = (2f * sigma * sigma).coerceAtLeast(1e-4f)
        var sum = 0f
        for (i in -radius..radius) {
            val w = exp(-(i * i) / denom)
            kernel[i + radius] = w
            sum += w
        }
        val invSum = if (sum > 0f) 1f / sum else 1f
        for (i in kernel.indices) {
            kernel[i] *= invSum
        }
        return kernel
    }

    private fun invert3x3(m: FloatArray): FloatArray {
        val a00 = m[0].toDouble(); val a01 = m[1].toDouble(); val a02 = m[2].toDouble()
        val a10 = m[3].toDouble(); val a11 = m[4].toDouble(); val a12 = m[5].toDouble()
        val a20 = m[6].toDouble(); val a21 = m[7].toDouble(); val a22 = m[8].toDouble()

        val c00 = a11 * a22 - a12 * a21
        val c01 = -(a10 * a22 - a12 * a20)
        val c02 = a10 * a21 - a11 * a20

        val c10 = -(a01 * a22 - a02 * a21)
        val c11 = a00 * a22 - a02 * a20
        val c12 = -(a00 * a21 - a01 * a20)

        val c20 = a01 * a12 - a02 * a11
        val c21 = -(a00 * a12 - a02 * a10)
        val c22 = a00 * a11 - a01 * a10

        val det = a00 * c00 + a01 * c01 + a02 * c02
        require(abs(det) > 1e-12) { "Singular AgX inset matrix" }
        val invDet = 1.0 / det
        return floatArrayOf(
            (c00 * invDet).toFloat(), (c10 * invDet).toFloat(), (c20 * invDet).toFloat(),
            (c01 * invDet).toFloat(), (c11 * invDet).toFloat(), (c21 * invDet).toFloat(),
            (c02 * invDet).toFloat(), (c12 * invDet).toFloat(), (c22 * invDet).toFloat(),
        )
    }
}
