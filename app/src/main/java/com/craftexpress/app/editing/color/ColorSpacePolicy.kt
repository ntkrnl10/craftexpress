package com.craftexpress.app.editing.color

import com.craftexpress.app.editing.export.ExportColorSpace
import com.craftexpress.app.editing.export.ExportFormat
import kotlin.math.abs

/**
 * Pure-Kotlin color-management decisions shared across decoding, previewing,
 * exporting, and UI status reporting.
 */
object ColorSpacePolicy {

    private const val PRIMARY_TOLERANCE = 0.025f
    private const val WHITE_POINT_TOLERANCE = 0.015f

    private const val D65_X = 0.3127f
    private const val D65_Y = 0.3290f

    // Linear-light CIE XYZ (D65) derived 3x3 conversion matrices (row-major).
    private val SRGB_TO_DISPLAY_P3 = floatArrayOf(
        0.822462f, 0.177538f, 0.000000f,
        0.033194f, 0.966806f, 0.000000f,
        0.017083f, 0.072397f, 0.910520f,
    )

    private val DISPLAY_P3_TO_SRGB = floatArrayOf(
        1.224940f, -0.224940f, 0.000000f,
        -0.042057f, 1.042057f, 0.000000f,
        -0.019638f, -0.078636f, 1.098274f,
    )

    private val ADOBE_RGB_TO_DISPLAY_P3 = floatArrayOf(
        0.964720f, 0.035280f, 0.000000f,
        0.039457f, 0.960543f, 0.000000f,
        0.015596f, 0.066086f, 0.918318f,
    )

    private val BT_2020_TO_DISPLAY_P3 = floatArrayOf(
        1.345804f, -0.255704f, -0.090100f,
        -0.054565f, 1.069182f, -0.014617f,
        0.000846f, -0.009120f, 1.008274f,
    )

    data class ExportColorDecision(
        val sourceColorSpace: SourceColorSpace,
        val targetWorkingColorSpace: WorkingColorSpace,
        val resolvedExportColorSpace: ExportColorSpace,
        val requiresColorConversion: Boolean,
        val hasWebpLegacyIccCaveat: Boolean,
    )

    fun classifyRgbPrimaries(
        rx: Float,
        ry: Float,
        gx: Float,
        gy: Float,
        bx: Float,
        by: Float,
        wx: Float,
        wy: Float,
        isWideGamut: Boolean,
    ): SourceColorSpace {
        if (!rx.isFinite() || !ry.isFinite() ||
            !gx.isFinite() || !gy.isFinite() ||
            !bx.isFinite() || !by.isFinite() ||
            !wx.isFinite() || !wy.isFinite()
        ) {
            return SourceColorSpace.UNKNOWN
        }

        val isD65 = abs(wx - D65_X) <= WHITE_POINT_TOLERANCE &&
            abs(wy - D65_Y) <= WHITE_POINT_TOLERANCE
        if (isD65) {
            if (matchesPrimaries(rx, ry, gx, gy, bx, by, 0.640f, 0.330f, 0.300f, 0.600f, 0.150f, 0.060f)) {
                return SourceColorSpace.SRGB
            }
            if (matchesPrimaries(rx, ry, gx, gy, bx, by, 0.680f, 0.320f, 0.265f, 0.690f, 0.150f, 0.060f)) {
                return SourceColorSpace.DISPLAY_P3
            }
            if (matchesPrimaries(rx, ry, gx, gy, bx, by, 0.640f, 0.330f, 0.210f, 0.710f, 0.150f, 0.060f)) {
                return SourceColorSpace.ADOBE_RGB
            }
            if (matchesPrimaries(rx, ry, gx, gy, bx, by, 0.708f, 0.292f, 0.170f, 0.797f, 0.131f, 0.046f)) {
                return SourceColorSpace.BT_2020
            }
        }

        return if (isWideGamut) {
            SourceColorSpace.OTHER_WIDE_GAMUT
        } else {
            SourceColorSpace.UNKNOWN
        }
    }

    fun resolveWorkingColorSpace(source: SourceColorSpace): WorkingColorSpace =
        when (source) {
            SourceColorSpace.SRGB,
            SourceColorSpace.UNKNOWN,
            -> WorkingColorSpace.SRGB
            SourceColorSpace.DISPLAY_P3,
            SourceColorSpace.ADOBE_RGB,
            SourceColorSpace.BT_2020,
            SourceColorSpace.OTHER_WIDE_GAMUT,
            -> WorkingColorSpace.DISPLAY_P3
        }

    fun resolveExportColorDecision(
        source: SourceColorSpace,
        requested: ExportColorSpace,
        format: ExportFormat,
        apiLevel: Int,
    ): ExportColorDecision {
        val targetWorking: WorkingColorSpace
        val requiresConversion: Boolean

        when (requested) {
            ExportColorSpace.PRESERVE_SOURCE -> {
                targetWorking = resolveWorkingColorSpace(source)
                requiresConversion = source == SourceColorSpace.ADOBE_RGB ||
                    source == SourceColorSpace.BT_2020 ||
                    source == SourceColorSpace.OTHER_WIDE_GAMUT
            }
            ExportColorSpace.SRGB -> {
                targetWorking = WorkingColorSpace.SRGB
                requiresConversion = source.isWideGamut
            }
            ExportColorSpace.DISPLAY_P3 -> {
                targetWorking = WorkingColorSpace.DISPLAY_P3
                requiresConversion = source != SourceColorSpace.DISPLAY_P3
            }
        }

        val hasWebpLegacyIccCaveat =
            format == ExportFormat.WEBP &&
                targetWorking == WorkingColorSpace.DISPLAY_P3 &&
                apiLevel < 30

        return ExportColorDecision(
            sourceColorSpace = source,
            targetWorkingColorSpace = targetWorking,
            resolvedExportColorSpace = targetWorking.toExportColorSpace(),
            requiresColorConversion = requiresConversion,
            hasWebpLegacyIccCaveat = hasWebpLegacyIccCaveat,
        )
    }

    fun exifColorSpaceTagValue(workingColorSpace: WorkingColorSpace): String =
        when (workingColorSpace) {
            WorkingColorSpace.SRGB -> "1"
            WorkingColorSpace.DISPLAY_P3 -> "65535"
        }

    fun convertLinearSrgbToDisplayP3(r: Float, g: Float, b: Float, out: FloatArray) {
        multiply3x3(SRGB_TO_DISPLAY_P3, r, g, b, out)
    }

    fun convertLinearDisplayP3ToSrgb(r: Float, g: Float, b: Float, out: FloatArray) {
        multiply3x3(DISPLAY_P3_TO_SRGB, r, g, b, out)
    }

    fun convertLinearAdobeRgbToDisplayP3(r: Float, g: Float, b: Float, out: FloatArray) {
        multiply3x3(ADOBE_RGB_TO_DISPLAY_P3, r, g, b, out)
    }

    fun convertLinearBt2020ToDisplayP3(r: Float, g: Float, b: Float, out: FloatArray) {
        multiply3x3(BT_2020_TO_DISPLAY_P3, r, g, b, out)
    }

    private fun multiply3x3(matrix: FloatArray, r: Float, g: Float, b: Float, out: FloatArray) {
        out[0] = matrix[0] * r + matrix[1] * g + matrix[2] * b
        out[1] = matrix[3] * r + matrix[4] * g + matrix[5] * b
        out[2] = matrix[6] * r + matrix[7] * g + matrix[8] * b
    }

    private fun matchesPrimaries(
        rx: Float,
        ry: Float,
        gx: Float,
        gy: Float,
        bx: Float,
        by: Float,
        targetRx: Float,
        targetRy: Float,
        targetGx: Float,
        targetGy: Float,
        targetBx: Float,
        targetBy: Float,
    ): Boolean =
        abs(rx - targetRx) <= PRIMARY_TOLERANCE &&
            abs(ry - targetRy) <= PRIMARY_TOLERANCE &&
            abs(gx - targetGx) <= PRIMARY_TOLERANCE &&
            abs(gy - targetGy) <= PRIMARY_TOLERANCE &&
            abs(bx - targetBx) <= PRIMARY_TOLERANCE &&
            abs(by - targetBy) <= PRIMARY_TOLERANCE
}
