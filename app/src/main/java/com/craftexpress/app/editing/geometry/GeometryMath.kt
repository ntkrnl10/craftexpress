package com.craftexpress.app.editing.geometry

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure-Kotlin geometry calculations ensuring identical crop, rotation, flip,
 * straighten, and inscribed-bounds behavior across preview, detail, and export.
 */
object GeometryMath {

    enum class CropHandle {
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT,
        LEFT,
        TOP,
        RIGHT,
        BOTTOM,
        MOVE,
    }

    data class IntRect(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    private const val BOUNDS_SAFETY_MARGIN = 1e-4f
    private const val ZERO_SNAP_DEGREES = 0.35f
    const val PERSPECTIVE_MAX_STRENGTH = 0.28f

    fun baseDimensions(
        sourceWidth: Int,
        sourceHeight: Int,
        rotationQuarterTurns: Int,
    ): Pair<Int, Int> {
        require(sourceWidth > 0 && sourceHeight > 0) {
            "Source dimensions must be positive ($sourceWidth x $sourceHeight)"
        }
        val normTurns = ((rotationQuarterTurns % 4) + 4) % 4
        return if (normTurns % 2 == 1) {
            sourceHeight to sourceWidth
        } else {
            sourceWidth to sourceHeight
        }
    }

    fun quantizeStraightenDegrees(rawDegrees: Float): Float {
        if (!rawDegrees.isFinite()) return 0f
        val clamped = rawDegrees.coerceIn(
            GeometryAdjustments.MIN_STRAIGHTEN_DEGREES,
            GeometryAdjustments.MAX_STRAIGHTEN_DEGREES,
        )
        if (abs(clamped) <= ZERO_SNAP_DEGREES) return 0f
        val tenth = (clamped * 10f).roundToInt() / 10f
        return if (tenth == 0f) 0f else tenth
    }

    fun quantizePerspective(raw: Float): Float {
        if (!raw.isFinite()) return 0f
        val clamped = raw.coerceIn(
            GeometryAdjustments.MIN_PERSPECTIVE,
            GeometryAdjustments.MAX_PERSPECTIVE,
        )
        if (abs(clamped) <= ZERO_SNAP_DEGREES) return 0f
        val tenth = (clamped * 10f).roundToInt() / 10f
        return if (tenth == 0f) 0f else tenth
    }

    fun applyPerspective(
        baseGeometry: GeometryAdjustments,
        verticalPerspective: Float,
        horizontalPerspective: Float,
    ): GeometryAdjustments {
        val valid = baseGeometry.validated()
        return valid.copy(
            verticalPerspective = quantizePerspective(verticalPerspective),
            horizontalPerspective = quantizePerspective(horizontalPerspective),
        ).validated()
    }

    /**
     * Returns the 8 corner coordinates `[tlX, tlY, trX, trY, brX, brY, blX, blY]` of the projected
     * quad prior to safe auto-scaling.
     */
    fun computeRawPerspectiveQuad(
        width: Float,
        height: Float,
        verticalPerspective: Float,
        horizontalPerspective: Float,
    ): FloatArray {
        val safeW = width.coerceAtLeast(1f)
        val safeH = height.coerceAtLeast(1f)
        val kv = (verticalPerspective.coerceIn(
            GeometryAdjustments.MIN_PERSPECTIVE,
            GeometryAdjustments.MAX_PERSPECTIVE,
        ) / GeometryAdjustments.MAX_PERSPECTIVE) * PERSPECTIVE_MAX_STRENGTH
        val kh = (horizontalPerspective.coerceIn(
            GeometryAdjustments.MIN_PERSPECTIVE,
            GeometryAdjustments.MAX_PERSPECTIVE,
        ) / GeometryAdjustments.MAX_PERSPECTIVE) * PERSPECTIVE_MAX_STRENGTH

        val dxTop = 0.5f * kv * safeW
        val dyLeft = 0.5f * kh * safeH
        return floatArrayOf(
            -dxTop, -dyLeft,
            safeW + dxTop, dyLeft,
            safeW - dxTop, safeH - dyLeft,
            dxTop, safeH + dyLeft,
        )
    }

    /**
     * Computes the minimum scale around the canvas center so all four viewport corners
     * `(0,0), (w,0), (w,h), (0,h)` remain strictly inside the projected quad (no black wedges).
     */
    fun computePerspectiveSafeScale(
        width: Float,
        height: Float,
        verticalPerspective: Float,
        horizontalPerspective: Float,
    ): Float {
        if (verticalPerspective == 0f && horizontalPerspective == 0f) return 1f
        val safeW = width.coerceAtLeast(1f)
        val safeH = height.coerceAtLeast(1f)
        val quad = computeRawPerspectiveQuad(safeW, safeH, verticalPerspective, horizontalPerspective)
        val cx = safeW * 0.5f
        val cy = safeH * 0.5f

        val cornerX = floatArrayOf(-cx, cx, cx, -cx)
        val cornerY = floatArrayOf(-cy, -cy, cy, cy)

        var minT = Float.POSITIVE_INFINITY
        for (c in 0 until 4) {
            val vx = cornerX[c]
            val vy = cornerY[c]
            var cornerT = Float.POSITIVE_INFINITY
            for (edge in 0 until 4) {
                val ax = quad[edge * 2] - cx
                val ay = quad[edge * 2 + 1] - cy
                val nextEdge = (edge + 1) % 4
                val bx = quad[nextEdge * 2] - cx
                val by = quad[nextEdge * 2 + 1] - cy
                val ex = bx - ax
                val ey = by - ay
                val denom = vx * ey - vy * ex
                if (abs(denom) <= 1e-6f) continue
                val t = (ax * ey - ay * ex) / denom
                val u = (ax * vy - ay * vx) / denom
                if (t > 1e-4f && u in -1e-3f..1.001f && t < cornerT) {
                    cornerT = t
                }
            }
            if (cornerT.isFinite() && cornerT < minT) {
                minT = cornerT
            }
        }
        return if (!minT.isFinite() || minT <= 1e-3f || minT >= 1f) {
            1f
        } else {
            (1f / minT) * 1.002f
        }
    }

    /**
     * Returns `[tlX, tlY, trX, trY, brX, brY, blX, blY]` automatically scaled around center to
     * cover `[0, width] x [0, height]` without any black wedges.
     */
    fun computeSafePerspectiveQuad(
        width: Float,
        height: Float,
        verticalPerspective: Float,
        horizontalPerspective: Float,
    ): FloatArray {
        val quad = computeRawPerspectiveQuad(width, height, verticalPerspective, horizontalPerspective)
        val scale = computePerspectiveSafeScale(width, height, verticalPerspective, horizontalPerspective)
        if (scale == 1f) return quad
        val cx = width.coerceAtLeast(1f) * 0.5f
        val cy = height.coerceAtLeast(1f) * 0.5f
        for (i in 0 until 4) {
            quad[i * 2] = cx + (quad[i * 2] - cx) * scale
            quad[i * 2 + 1] = cy + (quad[i * 2 + 1] - cy) * scale
        }
        return quad
    }

    fun isPointInConvexQuad(
        px: Float,
        py: Float,
        quad: FloatArray,
        eps: Float = 1e-3f,
    ): Boolean {
        if (quad.size < 8) return false
        var hasPos = false
        var hasNeg = false
        for (i in 0 until 4) {
            val x1 = quad[i * 2]
            val y1 = quad[i * 2 + 1]
            val j = (i + 1) % 4
            val x2 = quad[j * 2]
            val y2 = quad[j * 2 + 1]
            val cross = (x2 - x1) * (py - y1) - (y2 - y1) * (px - x1)
            if (cross > eps) hasPos = true
            if (cross < -eps) hasNeg = true
            if (hasPos && hasNeg) return false
        }
        return true
    }

    fun isCropWithinRotatedBounds(
        crop: CropRect,
        baseWidth: Int,
        baseHeight: Int,
        straightenDegrees: Float,
        tolerance: Float = 1e-3f,
    ): Boolean {
        if (baseWidth <= 0 || baseHeight <= 0) return false
        val valid = crop.validated()
        if (straightenDegrees == 0f) {
            return valid.left >= -tolerance &&
                valid.top >= -tolerance &&
                valid.right <= 1f + tolerance &&
                valid.bottom <= 1f + tolerance
        }

        val halfW = baseWidth * 0.5f
        val halfH = baseHeight * 0.5f
        val theta = straightenDegrees * PI.toFloat() / 180f
        val cosT = cos(theta)
        val sinT = sin(theta)

        val xValues = floatArrayOf(
            (valid.left - 0.5f) * baseWidth,
            (valid.right - 0.5f) * baseWidth,
        )
        val yValues = floatArrayOf(
            (valid.top - 0.5f) * baseHeight,
            (valid.bottom - 0.5f) * baseHeight,
        )

        for (x in xValues) {
            for (y in yValues) {
                val u = x * cosT + y * sinT
                val v = -x * sinT + y * cosT
                if (abs(u) > halfW + tolerance || abs(v) > halfH + tolerance) {
                    return false
                }
            }
        }
        return true
    }

    /**
     * Constrains [crop] inside the rotated base canvas so straightening never exposes
     * empty triangular corners. Preserves aspect ratio if shrinking is necessary.
     */
    fun constrainCropToRotatedBounds(
        crop: CropRect,
        baseWidth: Int,
        baseHeight: Int,
        straightenDegrees: Float,
    ): CropRect {
        val valid = crop.validated()
        if (straightenDegrees == 0f || baseWidth <= 0 || baseHeight <= 0) {
            return valid
        }

        val safeA = baseWidth * 0.5f * (1f - BOUNDS_SAFETY_MARGIN)
        val safeB = baseHeight * 0.5f * (1f - BOUNDS_SAFETY_MARGIN)

        var cx = (valid.centerX - 0.5f) * baseWidth
        var cy = (valid.centerY - 0.5f) * baseHeight
        var hx = valid.width * 0.5f * baseWidth
        var hy = valid.height * 0.5f * baseHeight

        val theta = straightenDegrees * PI.toFloat() / 180f
        val cosT = cos(theta)
        val sinT = sin(theta)
        val absCos = abs(cosT)
        val absSin = abs(sinT)

        var extentU = hx * absCos + hy * absSin
        var extentV = hx * absSin + hy * absCos

        if (extentU > safeA || extentV > safeB) {
            val scaleU = if (extentU > 1e-6f) safeA / extentU else 1f
            val scaleV = if (extentV > 1e-6f) safeB / extentV else 1f
            val scale = min(scaleU, scaleV).coerceIn(0f, 1f)
            hx *= scale
            hy *= scale
            extentU = hx * absCos + hy * absSin
            extentV = hx * absSin + hy * absCos
        }

        // Clamp rotated center inside remaining headroom
        val uc = cx * cosT + cy * sinT
        val vc = -cx * sinT + cy * cosT
        val maxUc = (safeA - extentU).coerceAtLeast(0f)
        val maxVc = (safeB - extentV).coerceAtLeast(0f)
        val clampedUc = uc.coerceIn(-maxUc, maxUc)
        val clampedVc = vc.coerceIn(-maxVc, maxVc)

        cx = clampedUc * cosT - clampedVc * sinT
        cy = clampedUc * sinT + clampedVc * cosT

        val normCx = cx / baseWidth + 0.5f
        val normCy = cy / baseHeight + 0.5f
        val normHx = hx / baseWidth
        val normHy = hy / baseHeight

        return CropRect(
            left = normCx - normHx,
            top = normCy - normHy,
            right = normCx + normHx,
            bottom = normCy + normHy,
        ).validated()
    }

    fun computeOutputDimensions(
        sourceWidth: Int,
        sourceHeight: Int,
        geometry: GeometryAdjustments,
    ): Pair<Int, Int> {
        require(sourceWidth > 0 && sourceHeight > 0) {
            "Source dimensions must be positive ($sourceWidth x $sourceHeight)"
        }
        val valid = geometry.validated()
        if (valid.isIdentity) {
            return sourceWidth to sourceHeight
        }
        val (baseW, baseH) = baseDimensions(sourceWidth, sourceHeight, valid.normalizedQuarterTurns)
        val constrainedCrop = constrainCropToRotatedBounds(
            crop = valid.cropRect,
            baseWidth = baseW,
            baseHeight = baseH,
            straightenDegrees = valid.straightenDegrees,
        )
        val outW = (constrainedCrop.width * baseW).roundToInt().coerceAtLeast(1)
        val outH = (constrainedCrop.height * baseH).roundToInt().coerceAtLeast(1)
        return outW to outH
    }

    fun rotateClockwise(geometry: GeometryAdjustments): GeometryAdjustments {
        val valid = geometry.validated()
        val r = valid.cropRect
        return valid.copy(
            rotationQuarterTurns = (valid.normalizedQuarterTurns + 1) % 4,
            flipHorizontal = valid.flipVertical,
            flipVertical = valid.flipHorizontal,
            cropRect = CropRect(
                left = 1f - r.bottom,
                top = r.left,
                right = 1f - r.top,
                bottom = r.right,
            ).validated(),
            aspectRatioInverted = if (valid.aspectRatioPreset.supportsOrientationFlip) {
                !valid.aspectRatioInverted
            } else {
                false
            },
        ).validated()
    }

    fun rotateCounterClockwise(geometry: GeometryAdjustments): GeometryAdjustments {
        val valid = geometry.validated()
        val r = valid.cropRect
        return valid.copy(
            rotationQuarterTurns = (valid.normalizedQuarterTurns + 3) % 4,
            flipHorizontal = valid.flipVertical,
            flipVertical = valid.flipHorizontal,
            cropRect = CropRect(
                left = r.top,
                top = 1f - r.right,
                right = r.bottom,
                bottom = 1f - r.left,
            ).validated(),
            aspectRatioInverted = if (valid.aspectRatioPreset.supportsOrientationFlip) {
                !valid.aspectRatioInverted
            } else {
                false
            },
        ).validated()
    }

    fun toggleFlipHorizontal(geometry: GeometryAdjustments): GeometryAdjustments {
        val valid = geometry.validated()
        val r = valid.cropRect
        val flippedAngle = -valid.straightenDegrees
        return valid.copy(
            flipHorizontal = !valid.flipHorizontal,
            straightenDegrees = if (flippedAngle == 0f) 0f else flippedAngle,
            cropRect = CropRect(
                left = 1f - r.right,
                top = r.top,
                right = 1f - r.left,
                bottom = r.bottom,
            ).validated(),
        ).validated()
    }

    fun toggleFlipVertical(geometry: GeometryAdjustments): GeometryAdjustments {
        val valid = geometry.validated()
        val r = valid.cropRect
        val flippedAngle = -valid.straightenDegrees
        return valid.copy(
            flipVertical = !valid.flipVertical,
            straightenDegrees = if (flippedAngle == 0f) 0f else flippedAngle,
            cropRect = CropRect(
                left = r.left,
                top = 1f - r.bottom,
                right = r.right,
                bottom = 1f - r.top,
            ).validated(),
        ).validated()
    }

    fun applyStraighten(
        baseGeometry: GeometryAdjustments,
        degrees: Float,
        sourceWidth: Int,
        sourceHeight: Int,
    ): GeometryAdjustments {
        val valid = baseGeometry.validated()
        val quantized = quantizeStraightenDegrees(degrees)
        val (baseW, baseH) = baseDimensions(sourceWidth, sourceHeight, valid.normalizedQuarterTurns)
        val constrainedCrop = constrainCropToRotatedBounds(
            crop = valid.cropRect,
            baseWidth = baseW,
            baseHeight = baseH,
            straightenDegrees = quantized,
        )
        return valid.copy(
            straightenDegrees = quantized,
            cropRect = constrainedCrop,
        ).validated()
    }

    fun applyAspectRatio(
        geometry: GeometryAdjustments,
        preset: AspectRatioPreset,
        inverted: Boolean,
        sourceWidth: Int,
        sourceHeight: Int,
    ): GeometryAdjustments {
        val valid = geometry.validated()
        val (baseW, baseH) = baseDimensions(sourceWidth, sourceHeight, valid.normalizedQuarterTurns)
        if (preset == AspectRatioPreset.FREE) {
            return valid.copy(
                aspectRatioPreset = AspectRatioPreset.FREE,
                aspectRatioInverted = false,
            ).validated()
        }

        val effectiveInverted = if (preset.supportsOrientationFlip) inverted else false
        val targetAspect = preset.resolveAspectRatio(baseW, baseH, effectiveInverted)!!
        val normRatio = targetAspect * (baseHeightFraction(baseW, baseH))

        // Fit the target aspect centered inside the existing crop box
        val current = valid.cropRect
        val currentW = current.width
        val currentH = current.height
        val newW: Float
        val newH: Float
        if (currentW / currentH > normRatio) {
            newH = currentH.coerceAtLeast(CropRect.MIN_SIZE)
            newW = (newH * normRatio).coerceAtLeast(CropRect.MIN_SIZE)
        } else {
            newW = currentW.coerceAtLeast(CropRect.MIN_SIZE)
            newH = (newW / normRatio).coerceAtLeast(CropRect.MIN_SIZE)
        }

        val cx = current.centerX
        val cy = current.centerY
        val fitted = CropRect(
            left = cx - newW * 0.5f,
            top = cy - newH * 0.5f,
            right = cx + newW * 0.5f,
            bottom = cy + newH * 0.5f,
        )
        val constrained = constrainCropToRotatedBounds(
            crop = fitted,
            baseWidth = baseW,
            baseHeight = baseH,
            straightenDegrees = valid.straightenDegrees,
        )
        return valid.copy(
            cropRect = constrained,
            aspectRatioPreset = preset,
            aspectRatioInverted = effectiveInverted,
        ).validated()
    }

    /**
     * Computes updated normalized crop rectangle while dragging [handle] by `(deltaNormX, deltaNormY)`,
     * enforcing [lockedAspectRatio] (if non-null) and rotated inscribed bounds.
     */
    fun dragCropHandle(
        initial: CropRect,
        handle: CropHandle,
        deltaNormX: Float,
        deltaNormY: Float,
        baseWidth: Int,
        baseHeight: Int,
        straightenDegrees: Float,
        lockedAspectRatio: Float?,
    ): CropRect {
        val start = initial.validated()
        if (handle == CropHandle.MOVE) {
            val shifted = CropRect(
                left = (start.left + deltaNormX).coerceIn(0f, 1f - start.width),
                top = (start.top + deltaNormY).coerceIn(0f, 1f - start.height),
                right = (start.left + deltaNormX).coerceIn(0f, 1f - start.width) + start.width,
                bottom = (start.top + deltaNormY).coerceIn(0f, 1f - start.height) + start.height,
            )
            return constrainCropToRotatedBounds(shifted, baseWidth, baseHeight, straightenDegrees)
        }

        val normRatio = lockedAspectRatio?.times(baseHeightFraction(baseWidth, baseHeight))
        val candidate = buildDragCandidate(
            start = start,
            handle = handle,
            dx = deltaNormX,
            dy = deltaNormY,
            normAspectRatio = normRatio,
        )

        if (isCropWithinRotatedBounds(candidate, baseWidth, baseHeight, straightenDegrees, tolerance = 0f)) {
            return candidate
        }

        // Binary-search largest valid step along drag so opposite corner/edge stays anchored cleanly
        var lo = 0f
        var hi = 1f
        var foundValid = false
        var best = candidate
        for (step in 0 until 14) {
            val mid = (lo + hi) * 0.5f
            val probe = buildDragCandidate(
                start = start,
                handle = handle,
                dx = deltaNormX * mid,
                dy = deltaNormY * mid,
                normAspectRatio = normRatio,
            )
            if (isCropWithinRotatedBounds(probe, baseWidth, baseHeight, straightenDegrees, tolerance = 0f)) {
                best = probe
                foundValid = true
                lo = mid
            } else {
                hi = mid
            }
        }
        return if (foundValid) {
            best
        } else {
            constrainCropToRotatedBounds(
                crop = buildDragCandidate(start, handle, 0f, 0f, normRatio),
                baseWidth = baseWidth,
                baseHeight = baseHeight,
                straightenDegrees = straightenDegrees,
            )
        }
    }

    /**
     * Inverse-maps the constrained crop corners back into EXIF-oriented source pixel coordinates,
     * padded by [marginPx], for memory-efficient region decoding via `ImageDecoder.setCrop`.
     */
    fun computeSourceBoundingRect(
        sourceWidth: Int,
        sourceHeight: Int,
        geometry: GeometryAdjustments,
        marginPx: Int = 2,
    ): IntRect {
        require(sourceWidth > 0 && sourceHeight > 0) {
            "Source dimensions must be positive"
        }
        val valid = geometry.validated()
        if (valid.isIdentity || valid.hasPerspective) {
            return IntRect(0, 0, sourceWidth, sourceHeight)
        }

        val quarterTurns = valid.normalizedQuarterTurns
        val (baseW, baseH) = baseDimensions(sourceWidth, sourceHeight, quarterTurns)
        val crop = constrainCropToRotatedBounds(
            crop = valid.cropRect,
            baseWidth = baseW,
            baseHeight = baseH,
            straightenDegrees = valid.straightenDegrees,
        )

        val theta = valid.straightenDegrees * PI.toFloat() / 180f
        val cosT = cos(theta)
        val sinT = sin(theta)

        val xValues = floatArrayOf(
            (crop.left - 0.5f) * baseW,
            (crop.right - 0.5f) * baseW,
        )
        val yValues = floatArrayOf(
            (crop.top - 0.5f) * baseH,
            (crop.bottom - 0.5f) * baseH,
        )

        var minSx = Float.POSITIVE_INFINITY
        var minSy = Float.POSITIVE_INFINITY
        var maxSx = Float.NEGATIVE_INFINITY
        var maxSy = Float.NEGATIVE_INFINITY

        for (x in xValues) {
            for (y in yValues) {
                // 1. Inverse straighten
                val u = x * cosT + y * sinT
                val v = -x * sinT + y * cosT
                // 2. Inverse flip
                val uf = if (valid.flipHorizontal) -u else u
                val vf = if (valid.flipVertical) -v else v
                // 3. Inverse 90-deg CW rotation
                val (sxCentered, syCentered) = when (quarterTurns) {
                    0 -> uf to vf
                    1 -> vf to -uf
                    2 -> -uf to -vf
                    else -> -vf to uf
                }
                val sx = sxCentered + sourceWidth * 0.5f
                val sy = syCentered + sourceHeight * 0.5f
                minSx = min(minSx, sx)
                minSy = min(minSy, sy)
                if (sx > maxSx) maxSx = sx
                if (sy > maxSy) maxSy = sy
            }
        }

        val l = (floor(minSx).toInt() - marginPx).coerceIn(0, sourceWidth - 1)
        val t = (floor(minSy).toInt() - marginPx).coerceIn(0, sourceHeight - 1)
        val r = (ceil(maxSx).toInt() + marginPx).coerceIn(l + 1, sourceWidth)
        val b = (ceil(maxSy).toInt() + marginPx).coerceIn(t + 1, sourceHeight)
        return IntRect(l, t, r, b)
    }

    private fun baseHeightFraction(baseWidth: Int, baseHeight: Int): Float =
        baseHeight.toFloat() / baseWidth.toFloat()

    private fun buildDragCandidate(
        start: CropRect,
        handle: CropHandle,
        dx: Float,
        dy: Float,
        normAspectRatio: Float?,
    ): CropRect {
        if (normAspectRatio == null) {
            var l = start.left
            var t = start.top
            var r = start.right
            var b = start.bottom
            if (handle == CropHandle.TOP_LEFT || handle == CropHandle.LEFT || handle == CropHandle.BOTTOM_LEFT) {
                l = (l + dx).coerceIn(0f, r - CropRect.MIN_SIZE)
            }
            if (handle == CropHandle.TOP_RIGHT || handle == CropHandle.RIGHT || handle == CropHandle.BOTTOM_RIGHT) {
                r = (r + dx).coerceIn(l + CropRect.MIN_SIZE, 1f)
            }
            if (handle == CropHandle.TOP_LEFT || handle == CropHandle.TOP || handle == CropHandle.TOP_RIGHT) {
                t = (t + dy).coerceIn(0f, b - CropRect.MIN_SIZE)
            }
            if (handle == CropHandle.BOTTOM_LEFT || handle == CropHandle.BOTTOM || handle == CropHandle.BOTTOM_RIGHT) {
                b = (b + dy).coerceIn(t + CropRect.MIN_SIZE, 1f)
            }
            return CropRect(l, t, r, b).validated()
        }

        // Aspect-locked dragging preserving the opposite corner or edge center
        val minW = maxOf(CropRect.MIN_SIZE, CropRect.MIN_SIZE * normAspectRatio)
        val minH = minW / normAspectRatio

        return when (handle) {
            CropHandle.TOP_LEFT -> {
                val anchorX = start.right
                val anchorY = start.bottom
                val maxW = min(anchorX, anchorY * normAspectRatio)
                val targetW = (anchorX - (start.left + dx)).coerceIn(minW, maxW)
                val targetH = targetW / normAspectRatio
                CropRect(anchorX - targetW, anchorY - targetH, anchorX, anchorY)
            }
            CropHandle.TOP_RIGHT -> {
                val anchorX = start.left
                val anchorY = start.bottom
                val maxW = min(1f - anchorX, anchorY * normAspectRatio)
                val targetW = ((start.right + dx) - anchorX).coerceIn(minW, maxW)
                val targetH = targetW / normAspectRatio
                CropRect(anchorX, anchorY - targetH, anchorX + targetW, anchorY)
            }
            CropHandle.BOTTOM_LEFT -> {
                val anchorX = start.right
                val anchorY = start.top
                val maxW = min(anchorX, (1f - anchorY) * normAspectRatio)
                val targetW = (anchorX - (start.left + dx)).coerceIn(minW, maxW)
                val targetH = targetW / normAspectRatio
                CropRect(anchorX - targetW, anchorY, anchorX, anchorY + targetH)
            }
            CropHandle.BOTTOM_RIGHT -> {
                val anchorX = start.left
                val anchorY = start.top
                val maxW = min(1f - anchorX, (1f - anchorY) * normAspectRatio)
                val targetW = ((start.right + dx) - anchorX).coerceIn(minW, maxW)
                val targetH = targetW / normAspectRatio
                CropRect(anchorX, anchorY, anchorX + targetW, anchorY + targetH)
            }
            CropHandle.LEFT, CropHandle.RIGHT -> {
                val anchorCy = start.centerY
                val maxHalfH = min(anchorCy, 1f - anchorCy)
                val anchorX = if (handle == CropHandle.LEFT) start.right else start.left
                val rawW = if (handle == CropHandle.LEFT) anchorX - (start.left + dx) else (start.right + dx) - anchorX
                val maxWFromX = if (handle == CropHandle.LEFT) anchorX else 1f - anchorX
                val maxW = min(maxWFromX, maxHalfH * 2f * normAspectRatio)
                val targetW = rawW.coerceIn(minW, maxW)
                val halfH = (targetW / normAspectRatio) * 0.5f
                if (handle == CropHandle.LEFT) {
                    CropRect(anchorX - targetW, anchorCy - halfH, anchorX, anchorCy + halfH)
                } else {
                    CropRect(anchorX, anchorCy - halfH, anchorX + targetW, anchorCy + halfH)
                }
            }
            CropHandle.TOP, CropHandle.BOTTOM -> {
                val anchorCx = start.centerX
                val maxHalfW = min(anchorCx, 1f - anchorCx)
                val anchorY = if (handle == CropHandle.TOP) start.bottom else start.top
                val rawH = if (handle == CropHandle.TOP) anchorY - (start.top + dy) else (start.bottom + dy) - anchorY
                val maxHFromY = if (handle == CropHandle.TOP) anchorY else 1f - anchorY
                val maxH = min(maxHFromY, (maxHalfW * 2f) / normAspectRatio)
                val targetH = rawH.coerceIn(minH, maxH)
                val halfW = (targetH * normAspectRatio) * 0.5f
                if (handle == CropHandle.TOP) {
                    CropRect(anchorCx - halfW, anchorY - targetH, anchorCx + halfW, anchorY)
                } else {
                    CropRect(anchorCx - halfW, anchorY, anchorCx + halfW, anchorY + targetH)
                }
            }
            CropHandle.MOVE -> start
        }.validated()
    }
}
