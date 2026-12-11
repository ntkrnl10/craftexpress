package com.craftexpress.app.editing.watermark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-resolution export renderer baking [WatermarkAdjustments] cleanly inside photo bounds
 * (before any EXIF frame is applied).
 */
object WatermarkRenderer {

    fun drawOntoBitmap(
        target: Bitmap,
        watermark: WatermarkAdjustments,
        logoBitmap: Bitmap?,
        accentColorArgb: Int = WatermarkColorPreset.ACCENT.argb,
    ) {
        val valid = watermark.validated()
        if (!valid.hasActiveWatermark) return
        val w = target.width.toFloat().coerceAtLeast(1f)
        val h = target.height.toFloat().coerceAtLeast(1f)
        val shortEdge = min(w, h)
        val alphaInt = ((valid.opacityPercent / 100f).coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        if (alphaInt == 0) return

        val canvas = Canvas(target)
        when (valid.mode) {
            WatermarkMode.NONE -> Unit
            WatermarkMode.TEXT -> {
                val cleanText = valid.text.trim()
                if (cleanText.isEmpty()) return

                val baseColor = if (valid.colorPreset == WatermarkColorPreset.ACCENT) {
                    accentColorArgb
                } else {
                    valid.colorPreset.argb
                }
                val typeface = when (valid.textStyle) {
                    WatermarkTextStyle.REGULAR -> Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                    WatermarkTextStyle.BOLD -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    WatermarkTextStyle.ITALIC -> Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
                    WatermarkTextStyle.MONOSPACE -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                }
                val rawTextSize = (shortEdge * (valid.sizePercent / 100f) * 0.28f).coerceAtLeast(14f)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = baseColor
                    alpha = alphaInt
                    this.typeface = typeface
                    textSize = rawTextSize
                    val shadowAlpha = (alphaInt * 0.45f).roundToInt()
                    val shadowColor = if (valid.colorPreset == WatermarkColorPreset.BLACK) {
                        (shadowAlpha shl 24) or 0xFFFFFF
                    } else {
                        (shadowAlpha shl 24) or 0x000000
                    }
                    setShadowLayer(rawTextSize * 0.12f, 0f, rawTextSize * 0.05f, shadowColor)
                }

                val maxAllowedWidth = w * (1f - 2f * (valid.marginPercent / 100f)).coerceIn(0.3f, 0.96f)
                val measuredW = paint.measureText(cleanText).coerceAtLeast(1f)
                if (measuredW > maxAllowedWidth) {
                    paint.textSize = (rawTextSize * (maxAllowedWidth / measuredW)).coerceAtLeast(10f)
                }

                val bounds = Rect()
                paint.getTextBounds(cleanText, 0, cleanText.length, bounds)
                val textW = paint.measureText(cleanText).coerceAtLeast(1f)
                val textH = bounds.height().toFloat().coerceAtLeast(paint.textSize)

                val box = WatermarkLayoutMath.computeAnchorRect(
                    containerW = w,
                    containerH = h,
                    contentW = textW,
                    contentH = textH,
                    anchor = valid.anchor,
                    marginPercent = valid.marginPercent,
                )
                val baselineY = box.top - bounds.top
                canvas.drawText(cleanText, box.left, baselineY, paint)
            }
            WatermarkMode.LOGO -> {
                if (logoBitmap == null || logoBitmap.isRecycled) return
                val logoRatio = logoBitmap.width.toFloat().coerceAtLeast(1f) /
                    logoBitmap.height.toFloat().coerceAtLeast(1f)
                val targetW = (shortEdge * (valid.sizePercent / 100f)).coerceIn(8f, w * 0.85f)
                val targetH = (targetW / logoRatio).coerceIn(8f, h * 0.85f)
                val finalW = targetH * logoRatio

                val box = WatermarkLayoutMath.computeAnchorRect(
                    containerW = w,
                    containerH = h,
                    contentW = finalW,
                    contentH = targetH,
                    anchor = valid.anchor,
                    marginPercent = valid.marginPercent,
                )
                val dstRect = RectF(box.left, box.top, box.right, box.bottom)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = alphaInt
                }
                canvas.drawBitmap(logoBitmap, null, dstRect, paint)
            }
        }
    }
}
