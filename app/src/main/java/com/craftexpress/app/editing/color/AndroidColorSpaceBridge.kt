package com.craftexpress.app.editing.color

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Paint
import android.os.Build
import androidx.core.graphics.createBitmap
import java.nio.ByteBuffer

/**
 * Bridges Android platform [ColorSpace] objects to CraftExpress's explicit
 * [SourceColorSpace] and [WorkingColorSpace] model.
 */
object AndroidColorSpaceBridge {

    fun classify(colorSpace: ColorSpace?): SourceColorSpace {
        if (colorSpace == null) return SourceColorSpace.UNKNOWN

        val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
        val linearSrgb = ColorSpace.get(ColorSpace.Named.LINEAR_SRGB)
        val displayP3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        val adobeRgb = ColorSpace.get(ColorSpace.Named.ADOBE_RGB)
        val bt2020 = ColorSpace.get(ColorSpace.Named.BT2020)
        val extendedSrgb = ColorSpace.get(ColorSpace.Named.EXTENDED_SRGB)
        val linearExtendedSrgb = ColorSpace.get(ColorSpace.Named.LINEAR_EXTENDED_SRGB)

        return when (colorSpace) {
            srgb, linearSrgb -> SourceColorSpace.SRGB
            displayP3 -> SourceColorSpace.DISPLAY_P3
            adobeRgb -> SourceColorSpace.ADOBE_RGB
            bt2020 -> SourceColorSpace.BT_2020
            extendedSrgb, linearExtendedSrgb -> SourceColorSpace.OTHER_WIDE_GAMUT
            else -> {
                if (isHdrColorSpace(colorSpace)) {
                    SourceColorSpace.BT_2020
                } else {
                    classifyCustomColorSpace(colorSpace)
                }
            }
        }
    }

    fun toAndroidColorSpace(workingColorSpace: WorkingColorSpace): ColorSpace =
        when (workingColorSpace) {
            WorkingColorSpace.SRGB -> ColorSpace.get(ColorSpace.Named.SRGB)
            WorkingColorSpace.DISPLAY_P3 -> ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        }

    fun toWorkingColorSpaceOrDefault(colorSpace: ColorSpace?): WorkingColorSpace =
        when (classify(colorSpace)) {
            SourceColorSpace.DISPLAY_P3 -> WorkingColorSpace.DISPLAY_P3
            else -> WorkingColorSpace.SRGB
        }

    fun createTaggedBitmap(
        width: Int,
        height: Int,
        workingColorSpace: WorkingColorSpace,
    ): Bitmap = createBitmap(
        width = width,
        height = height,
        config = Bitmap.Config.ARGB_8888,
        hasAlpha = true,
        colorSpace = toAndroidColorSpace(workingColorSpace),
    )

    /**
     * Reads ARGB_8888 pixels in the bitmap's **native** color space without triggering
     * Android's implicit Display P3 -> sRGB gamut clipping in `Bitmap.getPixels()`.
     */
    fun readNativeArgbPixels(bitmap: Bitmap, outArgb: IntArray) {
        val pixelCount = bitmap.width * bitmap.height
        require(outArgb.size >= pixelCount) {
            "Output buffer (${outArgb.size}) must hold at least $pixelCount pixels"
        }
        val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
        if (bitmap.colorSpace == null || bitmap.colorSpace == srgb) {
            bitmap.getPixels(outArgb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return
        }

        val bytes = ByteArray(pixelCount * 4)
        bitmap.copyPixelsToBuffer(ByteBuffer.wrap(bytes))
        val premul = bitmap.isPremultiplied
        for (i in 0 until pixelCount) {
            val j = i * 4
            var r = bytes[j].toInt() and 0xFF
            var g = bytes[j + 1].toInt() and 0xFF
            var b = bytes[j + 2].toInt() and 0xFF
            val a = bytes[j + 3].toInt() and 0xFF
            if (premul) {
                if (a == 0) {
                    r = 0
                    g = 0
                    b = 0
                } else if (a < 255) {
                    val halfA = a ushr 1
                    r = ((r * 255 + halfA) / a).coerceIn(0, 255)
                    g = ((g * 255 + halfA) / a).coerceIn(0, 255)
                    b = ((b * 255 + halfA) / a).coerceIn(0, 255)
                }
            }
            outArgb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    /**
     * Writes ARGB_8888 pixels in the bitmap's **native** color space without triggering
     * Android's implicit sRGB -> Display P3 conversion in `Bitmap.setPixels()`.
     */
    fun writeNativeArgbPixels(bitmap: Bitmap, inArgb: IntArray) {
        val pixelCount = bitmap.width * bitmap.height
        require(bitmap.isMutable) { "Target bitmap must be mutable" }
        require(inArgb.size >= pixelCount) {
            "Input buffer (${inArgb.size}) must hold at least $pixelCount pixels"
        }
        val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
        if (bitmap.colorSpace == null || bitmap.colorSpace == srgb) {
            bitmap.setPixels(inArgb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            withNativePixelAccess(bitmap) {
                bitmap.setPixels(inArgb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            }
            return
        }

        val bytes = ByteArray(pixelCount * 4)
        val premul = bitmap.isPremultiplied
        for (i in 0 until pixelCount) {
            val argb = inArgb[i]
            val a = (argb ushr 24) and 0xFF
            var r = (argb ushr 16) and 0xFF
            var g = (argb ushr 8) and 0xFF
            var b = argb and 0xFF
            if (premul) {
                if (a == 0) {
                    r = 0
                    g = 0
                    b = 0
                } else if (a < 255) {
                    r = (r * a + 127) / 255
                    g = (g * a + 127) / 255
                    b = (b * a + 127) / 255
                }
            }
            val j = i * 4
            bytes[j] = r.toByte()
            bytes[j + 1] = g.toByte()
            bytes[j + 2] = b.toByte()
            bytes[j + 3] = a.toByte()
        }
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
    }

    /**
     * Temporarily suspends Skia color-space conversion during raw `getPixels`/`setPixels`
     * strip operations on an exclusively owned mutable [ARGB_8888] bitmap, then restores its
     * original [ColorSpace] before encoding or display.
     */
    inline fun <T> withNativePixelAccess(bitmap: Bitmap, block: () -> T): T {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && bitmap.isMutable) {
            val original = bitmap.colorSpace
            val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
            if (original != null && original != srgb) {
                bitmap.setColorSpace(srgb)
                return try {
                    block()
                } finally {
                    bitmap.setColorSpace(original)
                }
            }
        }
        return block()
    }

    /**
     * Ensures [source] is in [target]. When the color spaces already match,
     * returns [source] without allocation; otherwise creates a new tagged bitmap
     * and draws [source] through Skia's colorimetric pipeline (never relabeling).
     */
    fun convertBitmapColorSpaceIfNeeded(
        source: Bitmap,
        target: WorkingColorSpace,
    ): Bitmap {
        val current = toWorkingColorSpaceOrDefault(source.colorSpace)
        if (current == target && source.config == Bitmap.Config.ARGB_8888) {
            return source
        }
        val targetBitmap = createTaggedBitmap(source.width, source.height, target)
        val canvas = Canvas(targetBitmap)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, 0f, 0f, paint)
        return targetBitmap
    }

    private fun classifyCustomColorSpace(colorSpace: ColorSpace): SourceColorSpace {
        if (colorSpace is ColorSpace.Rgb) {
            val primaries = colorSpace.primaries
            val whitePoint = colorSpace.whitePoint
            if (primaries.size >= 6 && whitePoint.size >= 2) {
                return ColorSpacePolicy.classifyRgbPrimaries(
                    rx = primaries[0],
                    ry = primaries[1],
                    gx = primaries[2],
                    gy = primaries[3],
                    bx = primaries[4],
                    by = primaries[5],
                    wx = whitePoint[0],
                    wy = whitePoint[1],
                    isWideGamut = colorSpace.isWideGamut,
                )
            }
        }
        return if (colorSpace.isWideGamut) {
            SourceColorSpace.OTHER_WIDE_GAMUT
        } else {
            SourceColorSpace.UNKNOWN
        }
    }

    fun isHdrColorSpace(colorSpace: ColorSpace?): Boolean {
        if (colorSpace == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return false
        }
        val hlg = ColorSpace.get(ColorSpace.Named.BT2020_HLG)
        val pq = ColorSpace.get(ColorSpace.Named.BT2020_PQ)
        return colorSpace == hlg || colorSpace == pq
    }

    fun detectDynamicRange(
        bitmap: Bitmap?,
        colorSpace: ColorSpace? = bitmap?.colorSpace,
        hasGainmapXmpHeader: Boolean = false,
    ): DynamicRangeType {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && bitmap?.hasGainmap() == true) {
            return DynamicRangeType.ULTRA_HDR_GAINMAP
        }
        if (hasGainmapXmpHeader) {
            return DynamicRangeType.ULTRA_HDR_GAINMAP
        }
        if (isHdrColorSpace(colorSpace)) {
            return DynamicRangeType.HDR_10BIT
        }
        return DynamicRangeType.SDR_8BIT
    }
}
