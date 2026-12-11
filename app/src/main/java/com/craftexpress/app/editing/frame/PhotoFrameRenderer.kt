package com.craftexpress.app.editing.frame

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.WorkingColorSpace
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shared frame geometry metrics and full-resolution export renderer for [PhotoFrameAdjustments].
 */
object PhotoFrameRenderer {

    data class FrameBorderRatios(
        val sideRatio: Float,
        val topRatio: Float,
        val bottomRatio: Float,
        val backgroundColorArgb: Int,
        val primaryTextArgb: Int,
        val secondaryTextArgb: Int,
    )

    fun borderRatiosFor(frame: PhotoFrameAdjustments): FrameBorderRatios? = when (frame.style) {
        PhotoFrameStyle.NONE -> null
        PhotoFrameStyle.CLASSIC_WHITE -> FrameBorderRatios(
            sideRatio = 0.045f,
            topRatio = 0.045f,
            bottomRatio = if (frame.showMetadata) 0.105f else 0.045f,
            backgroundColorArgb = 0xFFFFFFFF.toInt(),
            primaryTextArgb = 0xFF1A1A1C.toInt(),
            secondaryTextArgb = 0xFF5C5C62.toInt(),
        )
        PhotoFrameStyle.POLAROID -> FrameBorderRatios(
            sideRatio = 0.055f,
            topRatio = 0.055f,
            bottomRatio = 0.21f,
            backgroundColorArgb = 0xFFFAFAFA.toInt(),
            primaryTextArgb = 0xFF1A1A1C.toInt(),
            secondaryTextArgb = 0xFF5C5C62.toInt(),
        )
        PhotoFrameStyle.FUJIFILM_EXIF -> FrameBorderRatios(
            sideRatio = 0.04f,
            topRatio = 0.04f,
            bottomRatio = 0.145f,
            backgroundColorArgb = 0xFFFFFFFF.toInt(),
            primaryTextArgb = 0xFF141416.toInt(),
            secondaryTextArgb = 0xFF55555B.toInt(),
        )
    }

    /**
     * Produces a newly allocated framed bitmap for full-resolution export while preserving
     * [workingColorSpace]. Never mutates or recycles [source].
     */
    fun renderFramedBitmap(
        source: Bitmap,
        frame: PhotoFrameAdjustments,
        caption: ExifFrameCaption,
        workingColorSpace: WorkingColorSpace,
    ): Bitmap {
        val ratios = borderRatiosFor(frame) ?: return source
        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)
        val shortEdge = min(srcW, srcH).toFloat()

        val sidePx = (shortEdge * ratios.sideRatio).roundToInt().coerceAtLeast(4)
        val topPx = (shortEdge * ratios.topRatio).roundToInt().coerceAtLeast(4)
        val bottomPx = (shortEdge * ratios.bottomRatio).roundToInt().coerceAtLeast(4)

        val outW = srcW + sidePx * 2
        val outH = srcH + topPx + bottomPx

        val framed = AndroidColorSpaceBridge.createTaggedBitmap(
            width = outW,
            height = outH,
            workingColorSpace = workingColorSpace,
        )
        val canvas = Canvas(framed)
        canvas.drawColor(ratios.backgroundColorArgb)
        canvas.drawBitmap(source, sidePx.toFloat(), topPx.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))

        if (frame.showMetadata) {
            val maxTextW = srcW * 0.90f
            val baseTextSize = (bottomPx * if (frame.style == PhotoFrameStyle.POLAROID) 0.16f else 0.24f)
                .coerceAtLeast(14f)

            val centerX = outW * 0.5f
            val areaTop = (topPx + srcH).toFloat()
            val areaCenterY = areaTop + bottomPx * 0.5f

            if (frame.style == PhotoFrameStyle.POLAROID && caption.cameraTitle != null && caption.specsLine != null) {
                val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = ratios.primaryTextArgb
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                    textSize = fittedTextSize(caption.cameraTitle, this, baseTextW = maxTextW, initialSize = baseTextSize * 1.05f)
                    letterSpacing = 0.08f
                }
                val specsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = ratios.secondaryTextArgb
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                    textAlign = Paint.Align.CENTER
                    textSize = fittedTextSize(caption.specsLine, this, baseTextW = maxTextW, initialSize = baseTextSize * 0.85f)
                }
                val lineGap = titlePaint.textSize * 0.45f
                canvas.drawText(
                    caption.cameraTitle,
                    centerX,
                    areaCenterY - lineGap * 0.5f,
                    titlePaint,
                )
                canvas.drawText(
                    caption.specsLine,
                    centerX,
                    areaCenterY + specsPaint.textSize + lineGap * 0.5f,
                    specsPaint,
                )
            } else {
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = ratios.primaryTextArgb
                    typeface = if (frame.style == PhotoFrameStyle.FUJIFILM_EXIF) {
                        Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    } else {
                        Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    }
                    textAlign = Paint.Align.CENTER
                    letterSpacing = 0.06f
                    textSize = fittedTextSize(caption.combinedLine, this, baseTextW = maxTextW, initialSize = baseTextSize)
                }
                val fontMetrics = textPaint.fontMetrics
                val baseline = areaCenterY - (fontMetrics.ascent + fontMetrics.descent) * 0.5f
                canvas.drawText(caption.combinedLine, centerX, baseline, textPaint)
            }
        }
        return framed
    }

    private fun fittedTextSize(
        text: String,
        paint: Paint,
        baseTextW: Float,
        initialSize: Float,
    ): Float {
        paint.textSize = initialSize
        val measured = paint.measureText(text).coerceAtLeast(1f)
        return if (measured > baseTextW) {
            (initialSize * (baseTextW / measured)).coerceAtLeast(10f)
        } else {
            initialSize
        }
    }
}
