package com.craftexpress.app.editing.vision

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.pipeline.AdjustmentMath
import java.io.BufferedWriter
import java.io.StringWriter
import java.util.Locale

/**
 * Exports CraftExpress's non-spatial tonal, curve, HSL, color-grading, and Vision (AgX + Look + active 3D LUT)
 * pipeline as a standard Adobe `.cube` 3D LUT (`33x33x33` by default).
 */
object CubeLutExporter {

    fun exportToString(
        adjustments: EditAdjustments,
        title: String = "CraftExpress Look",
        size: Int = CubeLut.DEFAULT_EXPORT_LUT_SIZE,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        customLut: CubeLut? = null,
    ): String {
        val sw = StringWriter(size * size * size * 24)
        BufferedWriter(sw).use { writer ->
            writeCube(
                writer = writer,
                adjustments = adjustments,
                title = title,
                size = size,
                workingColorSpace = workingColorSpace,
                customLut = customLut,
            )
        }
        return sw.toString()
    }

    fun writeCube(
        writer: BufferedWriter,
        adjustments: EditAdjustments,
        title: String = "CraftExpress Look",
        size: Int = CubeLut.DEFAULT_EXPORT_LUT_SIZE,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        customLut: CubeLut? = null,
    ) {
        require(size in CubeLut.MIN_LUT_SIZE..CubeLut.MAX_LUT_SIZE) {
            "Unsupported 3D LUT export size: $size"
        }
        val cleanTitle = title.trim().replace('\n', ' ').ifEmpty { "CraftExpress Look" }
        val valid = adjustments.validated()
        val compiled = AdjustmentMath.compile(valid, workingColorSpace)
        val vision = valid.vision
        val activeLut = customLut ?: if (vision.hasCustomLut) {
            CubeLutRegistry.resolve(vision.customLutId)
        } else {
            null
        }
        val lutStrength = vision.customLutStrength / 100f
        val lookStrength = vision.lookStrength / 100f
        val applyToneMap = vision.hasToneMapping
        val applyLook = vision.hasLookProfile
        val applyCustomLut = activeLut != null && vision.hasCustomLut

        val weightsScratch = if (compiled.hasColorGrading) FloatArray(3) else FloatArray(0)
        val rgbScratch = FloatArray(3)
        val toneScratch = FloatArray(3)
        val lookScratch = FloatArray(3)
        val invMaxIdx = 1f / (size - 1).toFloat()

        writer.write("TITLE \"")
        writer.write(cleanTitle)
        writer.write("\"\n")
        writer.write("LUT_3D_SIZE ")
        writer.write(size.toString())
        writer.write("\n")
        writer.write("DOMAIN_MIN 0.0 0.0 0.0\n")
        writer.write("DOMAIN_MAX 1.0 1.0 1.0\n")

        // Adobe .cube order: B slowest, G middle, R fastest
        for (bi in 0 until size) {
            val bIn = bi * invMaxIdx
            for (gi in 0 until size) {
                val gIn = gi * invMaxIdx
                for (ri in 0 until size) {
                    val rIn = ri * invMaxIdx
                    AdjustmentMath.processRgb(
                        srgbR = rIn,
                        srgbG = gIn,
                        srgbB = bIn,
                        compiled = compiled,
                        outRgb = rgbScratch,
                        scratchWeights = weightsScratch,
                    )
                    var sR = rgbScratch[0]
                    var sG = rgbScratch[1]
                    var sB = rgbScratch[2]

                    if (applyToneMap) {
                        HarmonixVisionProcessor.applyToneMappingLinear(
                            rIn = AdjustmentMath.srgbToLinear(sR.coerceIn(0f, 1f)),
                            gIn = AdjustmentMath.srgbToLinear(sG.coerceIn(0f, 1f)),
                            bIn = AdjustmentMath.srgbToLinear(sB.coerceIn(0f, 1f)),
                            toneMapper = vision.toneMapper,
                            highlightRollOff = vision.highlightRollOff,
                            outLinearRgb = toneScratch,
                        )
                        sR = AdjustmentMath.linearToSrgbExtended(toneScratch[0].coerceAtLeast(0f)).coerceIn(0f, 1f)
                        sG = AdjustmentMath.linearToSrgbExtended(toneScratch[1].coerceAtLeast(0f)).coerceIn(0f, 1f)
                        sB = AdjustmentMath.linearToSrgbExtended(toneScratch[2].coerceAtLeast(0f)).coerceIn(0f, 1f)
                    }

                    if (applyLook) {
                        HarmonixVisionProcessor.applyLookProfileSrgb(
                            rIn = sR,
                            gIn = sG,
                            bIn = sB,
                            profile = vision.lookProfile,
                            strength = lookStrength,
                            lumaR = workingColorSpace.lumaR,
                            lumaG = workingColorSpace.lumaG,
                            lumaB = workingColorSpace.lumaB,
                            outSrgb = lookScratch,
                        )
                        sR = lookScratch[0]
                        sG = lookScratch[1]
                        sB = lookScratch[2]
                    }

                    if (applyCustomLut && activeLut != null) {
                        activeLut.sampleTrilinear(sR, sG, sB, lutStrength, lookScratch)
                        sR = lookScratch[0]
                        sG = lookScratch[1]
                        sB = lookScratch[2]
                    }

                    writer.write(String.format(Locale.US, "%.6f %.6f %.6f\n", sR, sG, sB))
                }
            }
        }
        writer.flush()
    }
}
