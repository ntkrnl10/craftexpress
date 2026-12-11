package com.craftexpress.app.editing.geometry

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.pipeline.PreviewBufferPool

/**
 * Applies CraftExpress's canonical geometry transform ([GeometryAdjustments]) to an
 * EXIF-oriented [Bitmap] while strictly preserving the active [WorkingColorSpace].
 */
object GeometryBitmapTransformer {

    fun buildPerspectiveMatrix(
        width: Int,
        height: Int,
        verticalPerspective: Float,
        horizontalPerspective: Float,
    ): Matrix {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val src = floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h)
        val dst = GeometryMath.computeSafePerspectiveQuad(
            width = w,
            height = h,
            verticalPerspective = verticalPerspective,
            horizontalPerspective = horizontalPerspective,
        )
        return Matrix().apply {
            setPolyToPoly(src, 0, dst, 0, 4)
        }
    }

    /**
     * Builds the projective perspective matrix conjugated into source pixel coordinates so that
     * applying rotation + flip in Compose (`CroppedImagePreview` / `CropOverlay`) yields the exact
     * same visual transform as [buildCanonicalMatrix] in export.
     */
    fun buildSourceAlignedPerspectiveMatrix(
        sourceWidth: Int,
        sourceHeight: Int,
        geometry: GeometryAdjustments,
    ): Matrix {
        val valid = geometry.validated()
        if (!valid.hasPerspective) return Matrix()
        val turns = valid.normalizedQuarterTurns
        if (turns == 0 && !valid.flipHorizontal && !valid.flipVertical) {
            return buildPerspectiveMatrix(
                width = sourceWidth,
                height = sourceHeight,
                verticalPerspective = valid.verticalPerspective,
                horizontalPerspective = valid.horizontalPerspective,
            )
        }
        val (baseW, baseH) = GeometryMath.baseDimensions(sourceWidth, sourceHeight, turns)
        val toBase = Matrix().apply {
            postTranslate(-sourceWidth * 0.5f, -sourceHeight * 0.5f)
            if (turns != 0) postRotate(valid.rotationDegrees.toFloat())
            if (valid.flipHorizontal || valid.flipVertical) {
                postScale(
                    if (valid.flipHorizontal) -1f else 1f,
                    if (valid.flipVertical) -1f else 1f,
                )
            }
            postTranslate(baseW * 0.5f, baseH * 0.5f)
        }
        val invBase = Matrix()
        if (!toBase.invert(invBase)) {
            return buildPerspectiveMatrix(
                width = sourceWidth,
                height = sourceHeight,
                verticalPerspective = valid.verticalPerspective,
                horizontalPerspective = valid.horizontalPerspective,
            )
        }
        return Matrix(toBase).apply {
            postConcat(
                buildPerspectiveMatrix(
                    width = baseW,
                    height = baseH,
                    verticalPerspective = valid.verticalPerspective,
                    horizontalPerspective = valid.horizontalPerspective,
                ),
            )
            postConcat(invBase)
        }
    }

    /**
     * Zero-GC preview helper drawing [source] through projective homography into a pooled
     * [PreviewBufferPool.DoubleBufferedBitmapPair] without allocating per-frame bitmaps.
     */
    fun renderPerspectiveToPooledBitmap(
        source: Bitmap,
        geometry: GeometryAdjustments,
        targetPair: PreviewBufferPool.DoubleBufferedBitmapPair,
    ): Bitmap {
        val target = targetPair.nextWriteTarget()
        val matrix = buildSourceAlignedPerspectiveMatrix(
            sourceWidth = source.width,
            sourceHeight = source.height,
            geometry = geometry,
        )
        if (target.width != source.width || target.height != source.height) {
            matrix.postScale(
                target.width.toFloat() / source.width.coerceAtLeast(1).toFloat(),
                target.height.toFloat() / source.height.coerceAtLeast(1).toFloat(),
            )
        }
        val canvas = Canvas(target)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return target
    }

    fun buildCanonicalMatrix(
        fullSourceWidth: Int,
        fullSourceHeight: Int,
        geometry: GeometryAdjustments,
        outputWidth: Int,
        outputHeight: Int,
        sourceRegionLeft: Int = 0,
        sourceRegionTop: Int = 0,
    ): Matrix {
        val valid = geometry.validated()
        val (baseW, baseH) = GeometryMath.baseDimensions(
            sourceWidth = fullSourceWidth,
            sourceHeight = fullSourceHeight,
            rotationQuarterTurns = valid.normalizedQuarterTurns,
        )
        val crop = GeometryMath.constrainCropToRotatedBounds(
            crop = valid.cropRect,
            baseWidth = baseW,
            baseHeight = baseH,
            straightenDegrees = valid.straightenDegrees,
        )

        val scaleX = outputWidth.toFloat() / (crop.width * baseW.toFloat()).coerceAtLeast(1e-3f)
        val scaleY = outputHeight.toFloat() / (crop.height * baseH.toFloat()).coerceAtLeast(1e-3f)

        return Matrix().apply {
            if (sourceRegionLeft != 0 || sourceRegionTop != 0) {
                postTranslate(sourceRegionLeft.toFloat(), sourceRegionTop.toFloat())
            }
            postTranslate(-fullSourceWidth * 0.5f, -fullSourceHeight * 0.5f)
            if (valid.normalizedQuarterTurns != 0) {
                postRotate(valid.rotationDegrees.toFloat())
            }
            if (valid.flipHorizontal || valid.flipVertical) {
                postScale(
                    if (valid.flipHorizontal) -1f else 1f,
                    if (valid.flipVertical) -1f else 1f,
                )
            }
            if (valid.straightenDegrees != 0f) {
                postRotate(valid.straightenDegrees)
            }
            if (valid.hasPerspective) {
                postTranslate(baseW * 0.5f, baseH * 0.5f)
                postConcat(
                    buildPerspectiveMatrix(
                        width = baseW,
                        height = baseH,
                        verticalPerspective = valid.verticalPerspective,
                        horizontalPerspective = valid.horizontalPerspective,
                    ),
                )
                postTranslate(-crop.left * baseW.toFloat(), -crop.top * baseH.toFloat())
            } else {
                postTranslate(
                    (0.5f - crop.left) * baseW.toFloat(),
                    (0.5f - crop.top) * baseH.toFloat(),
                )
            }
            postScale(scaleX, scaleY)
        }
    }

    /**
     * Renders [source] into an [outputWidth] x [outputHeight] mutable ARGB_8888 bitmap tagged with
     * [workingColorSpace]. When [geometry] is identity and no scaling/region offset is needed,
     * returns [source] untouched for zero-loss bit-exact preservation.
     */
    fun transformBitmap(
        source: Bitmap,
        fullSourceWidth: Int,
        fullSourceHeight: Int,
        geometry: GeometryAdjustments,
        outputWidth: Int,
        outputHeight: Int,
        workingColorSpace: WorkingColorSpace,
        sourceRegionLeft: Int = 0,
        sourceRegionTop: Int = 0,
    ): Bitmap {
        val valid = geometry.validated()
        if (valid.isIdentity &&
            source.width == outputWidth &&
            source.height == outputHeight &&
            sourceRegionLeft == 0 &&
            sourceRegionTop == 0
        ) {
            return source
        }

        val matrix = buildCanonicalMatrix(
            fullSourceWidth = fullSourceWidth,
            fullSourceHeight = fullSourceHeight,
            geometry = valid,
            outputWidth = outputWidth,
            outputHeight = outputHeight,
            sourceRegionLeft = sourceRegionLeft,
            sourceRegionTop = sourceRegionTop,
        )
        val output = AndroidColorSpaceBridge.createTaggedBitmap(
            width = outputWidth,
            height = outputHeight,
            workingColorSpace = workingColorSpace,
        )
        val canvas = Canvas(output)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return output
    }
}
