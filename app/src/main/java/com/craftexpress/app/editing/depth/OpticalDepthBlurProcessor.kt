package com.craftexpress.app.editing.depth

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.pipeline.AdjustmentMath
import com.craftexpress.app.editing.pipeline.OutputQuantizer
import com.craftexpress.app.editing.pipeline.PreviewBufferPool
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Physically-inspired, strictly offline 32-bit linear-light Optical Depth Lens Blur processor.
 *
 * Features:
 * - Circle of Confusion (CoC) driven by normalized [DepthMapBuffer], [LensBlurAdjustments.focalDepth],
 *   and [LensBlurAdjustments.focusRange].
 * - Multi-ring shaped aperture gather (`CIRCULAR`, `HEXAGONAL`, `OCTAGONAL`) capped to
 *   [MAX_KERNEL_RADIUS_PX] for 4 GB RAM safety.
 * - Jimenez-style depth-occlusion weighting so blurred background pixels cannot bleed onto sharp
 *   foreground silhouettes.
 * - Linear-light specular [LensBlurAdjustments.bokehBoost] pre-gather bloom in out-of-focus regions.
 */
object OpticalDepthBlurProcessor {

    const val MAX_KERNEL_RADIUS_PX = 18
    const val HALF_RES_BOKEH_MIN_EDGE = 1024
    const val DEPTH_OCCLUSION_EPS = 0.06f
    const val SPECULAR_LUMA_THRESHOLD = 0.65f
    private const val INV_255 = 1f / 255f
    private const val DIST_STRIDE = MAX_KERNEL_RADIUS_PX + 1
    private val DIST_LUT = FloatArray(DIST_STRIDE * DIST_STRIDE) { idx ->
        val dx = idx / DIST_STRIDE
        val dy = idx % DIST_STRIDE
        hypot(dx.toFloat(), dy.toFloat())
    }

    private class TapTable(
        val dx: FloatArray,
        val dy: FloatArray,
    ) {
        val count: Int get() = dx.size
    }

    private val CIRCULAR_TAPS = buildTapTable(sides = 0)
    private val HEXAGONAL_TAPS = buildTapTable(sides = 6)
    private val OCTAGONAL_TAPS = buildTapTable(sides = 8)

    fun computeMaxKernelRadius(
        lensBlur: LensBlurAdjustments,
        resolutionScale: Float,
    ): Int {
        val valid = lensBlur.validated()
        if (!valid.hasActiveProcessing) return 0
        val clampedScale = resolutionScale.coerceIn(0.5f, 2.0f)
        return ((valid.blurAmount / 100f) * 14f * clampedScale)
            .roundToInt()
            .coerceIn(1, MAX_KERNEL_RADIUS_PX)
    }

    fun computeHaloRows(
        lensBlur: LensBlurAdjustments,
        resolutionScale: Float,
    ): Int {
        val maxR = computeMaxKernelRadius(lensBlur, resolutionScale)
        return if (maxR <= 0) 0 else maxR + HALF_RES_HALO_PADDING
    }

    fun computeFocusHalfBand(focusRange: Float): Float =
        (focusRange.coerceIn(0f, 100f) / 100f) * 0.25f

    fun computePixelCoC(
        pixelDepth: Float,
        lensBlur: LensBlurAdjustments,
        maxRadiusPx: Float,
    ): Float {
        if (maxRadiusPx <= 0f) return 0f
        val halfBand = computeFocusHalfBand(lensBlur.focusRange)
        val delta = abs(pixelDepth.coerceIn(0f, 1f) - lensBlur.focalDepth)
        if (delta <= halfBand) return 0f
        val norm = ((delta - halfBand) / 0.55f).coerceIn(0f, 1f)
        return norm * maxRadiusPx
    }

    /**
     * Full-buffer ARGB helper for standalone unit tests.
     * Guarantees a strict bit-exact copy when [lensBlur] is inactive or [depthMap] is null.
     */
    fun applyToArgbPixels(
        source: IntArray,
        destination: IntArray,
        width: Int,
        height: Int,
        lensBlur: LensBlurAdjustments,
        depthMap: DepthMapBuffer?,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        resolutionScale: Float = 1.0f,
        quantizationMode: OutputQuantizer.QuantizationMode = OutputQuantizer.DEFAULT_MODE,
    ) {
        if (width <= 0 || height <= 0) return
        val total = width * height
        require(source.size >= total && destination.size >= total) {
            "Buffers too small for $width x $height"
        }
        val valid = lensBlur.validated()
        if (!valid.hasActiveProcessing || depthMap == null) {
            if (source !== destination) {
                System.arraycopy(source, 0, destination, 0, total)
            }
            return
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

        applyLensBlurRows(
            srcRgb = srcRgb,
            dstRgb = dstRgb,
            width = width,
            readRows = height,
            startRow = 0,
            endRowExclusive = height,
            interiorStartRow = 0,
            globalStartRow = 0,
            fullImageHeight = height,
            lensBlur = valid,
            depthMap = depthMap,
            workingColorSpace = workingColorSpace,
            resolutionScale = resolutionScale,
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
     * Strip-safe row processor reading from [srcRgb] (`width * readRows * 3`) and writing
     * rows `[startRow, endRowExclusive)` into [dstRgb].
     *
     * Depth is always sampled using global image coordinates `(globalStartRow + (sy - interiorStartRow))`
     * so full-res strip exports match full-buffer processing cleanly with zero seams.
     *
     * When [forceHalfResGather] is true or both image dimensions reach [HALF_RES_BOKEH_MIN_EDGE],
     * executes the heavy 36-tap bokeh gather at 1/2 resolution (~4x faster) and bilinearly composites
     * blurred background against full-resolution sharp subject edges.
     */
    fun applyLensBlurRows(
        srcRgb: FloatArray,
        dstRgb: FloatArray,
        width: Int,
        readRows: Int,
        startRow: Int,
        endRowExclusive: Int,
        interiorStartRow: Int,
        globalStartRow: Int,
        fullImageHeight: Int,
        lensBlur: LensBlurAdjustments,
        depthMap: DepthMapBuffer,
        workingColorSpace: WorkingColorSpace,
        resolutionScale: Float,
        bufferPool: PreviewBufferPool? = null,
        forceHalfResGather: Boolean = false,
    ) {
        if (width <= 0 || readRows <= 0 || fullImageHeight <= 0) return
        val safeStart = startRow.coerceIn(0, readRows)
        val safeEnd = endRowExclusive.coerceIn(safeStart, readRows)
        if (safeStart >= safeEnd) return

        val valid = lensBlur.validated()
        val maxR = computeMaxKernelRadius(valid, resolutionScale)
        if (maxR <= 0) {
            if (srcRgb !== dstRgb) {
                val offset = safeStart * width * 3
                val count = (safeEnd - safeStart) * width * 3
                System.arraycopy(srcRgb, offset, dstRgb, offset, count)
            }
            return
        }

        val useHalfRes = forceHalfResGather ||
            (width >= HALF_RES_BOKEH_MIN_EDGE && fullImageHeight >= HALF_RES_BOKEH_MIN_EDGE)
        val halo = if (useHalfRes) maxR + HALF_RES_HALO_PADDING else maxR
        var winStart = max(0, safeStart - halo)
        if (useHalfRes && winStart > 0 && ((globalStartRow + (winStart - interiorStartRow)) and 1) != 0) {
            winStart -= 1
        }
        val winEnd = min(readRows, safeEnd + halo)
        val winRows = winEnd - winStart
        val winPixels = winRows * width

        val linWin = bufferPool?.borrowFloatArray(winPixels * 3) ?: FloatArray(winPixels * 3)
        val depthWin = bufferPool?.borrowFloatArray(winPixels) ?: FloatArray(winPixels)
        val cocWin = bufferPool?.borrowFloatArray(winPixels) ?: FloatArray(winPixels)
        val normXTable = bufferPool?.borrowFloatArray(width) ?: FloatArray(width)

        try {
            val maxRf = maxR.toFloat()
            val maxXDenom = (width - 1).coerceAtLeast(1).toFloat()
            val maxYDenom = (fullImageHeight - 1).coerceAtLeast(1).toFloat()
            for (x in 0 until width) {
                normXTable[x] = if (width > 1) x / maxXDenom else 0f
            }
            val lumaR = workingColorSpace.lumaR
            val lumaG = workingColorSpace.lumaG
            val lumaB = workingColorSpace.lumaB
            val bokehNorm = (valid.bokehBoost / 100f).coerceIn(0f, 1f)
            val hasBokehBoost = bokehNorm > 0f
            val invSpecularRange = 1f / (1f - SPECULAR_LUMA_THRESHOLD)
            val invMaxRf = 1f / maxRf

            for (wy in 0 until winRows) {
                val sy = winStart + wy
                val globalY = (globalStartRow + (sy - interiorStartRow)).coerceIn(0, fullImageHeight - 1)
                val normY = if (fullImageHeight > 1) globalY / maxYDenom else 0f
                val srcRowBase = sy * width * 3
                val winRowOff = wy * width

                for (x in 0 until width) {
                    val srcBase = srcRowBase + x * 3
                    var r = AdjustmentMath.srgbToLinear(srcRgb[srcBase].coerceIn(0f, 1f))
                    var g = AdjustmentMath.srgbToLinear(srcRgb[srcBase + 1].coerceIn(0f, 1f))
                    var b = AdjustmentMath.srgbToLinear(srcRgb[srcBase + 2].coerceIn(0f, 1f))

                    val d = depthMap.sampleBilinear(normXTable[x], normY)
                    val coc = computePixelCoC(d, valid, maxRf)

                    val pIdx = winRowOff + x
                    depthWin[pIdx] = d
                    cocWin[pIdx] = coc

                    if (hasBokehBoost && coc > 0.5f) {
                        val luma = lumaR * r + lumaG * g + lumaB * b
                        if (luma > SPECULAR_LUMA_THRESHOLD) {
                            val excess = ((luma - SPECULAR_LUMA_THRESHOLD) * invSpecularRange)
                                .coerceIn(0f, 2f)
                            val cocFactor = (coc * invMaxRf).coerceIn(0f, 1f)
                            val gain = 1f + bokehNorm * 3.5f * excess * cocFactor
                            r *= gain
                            g *= gain
                            b *= gain
                        }
                    }

                    val linBase = pIdx * 3
                    linWin[linBase] = r
                    linWin[linBase + 1] = g
                    linWin[linBase + 2] = b
                }
            }

            val taps = when (valid.apertureShape) {
                BokehApertureShape.CIRCULAR -> CIRCULAR_TAPS
                BokehApertureShape.HEXAGONAL -> HEXAGONAL_TAPS
                BokehApertureShape.OCTAGONAL -> OCTAGONAL_TAPS
            }

            if (useHalfRes) {
                applyHalfResBokehRows(
                    linWin = linWin,
                    depthWin = depthWin,
                    cocWin = cocWin,
                    dstRgb = dstRgb,
                    width = width,
                    safeStart = safeStart,
                    safeEnd = safeEnd,
                    winStart = winStart,
                    winRows = winRows,
                    interiorStartRow = interiorStartRow,
                    globalStartRow = globalStartRow,
                    fullImageHeight = fullImageHeight,
                    maxRf = maxRf,
                    taps = taps,
                    bufferPool = bufferPool,
                )
            } else {
                applyFullResBokehRows(
                    linWin = linWin,
                    depthWin = depthWin,
                    cocWin = cocWin,
                    dstRgb = dstRgb,
                    width = width,
                    safeStart = safeStart,
                    safeEnd = safeEnd,
                    winStart = winStart,
                    winEnd = winEnd,
                    maxRf = maxRf,
                    taps = taps,
                )
            }
        } finally {
            bufferPool?.returnFloatArray(linWin)
            bufferPool?.returnFloatArray(depthWin)
            bufferPool?.returnFloatArray(cocWin)
            bufferPool?.returnFloatArray(normXTable)
        }
    }

    private fun applyFullResBokehRows(
        linWin: FloatArray,
        depthWin: FloatArray,
        cocWin: FloatArray,
        dstRgb: FloatArray,
        width: Int,
        safeStart: Int,
        safeEnd: Int,
        winStart: Int,
        winEnd: Int,
        maxRf: Float,
        taps: TapTable,
    ) {
        val tapDx = taps.dx
        val tapDy = taps.dy
        val tapCount = taps.count

        for (y in safeStart until safeEnd) {
            val wy = y - winStart
            val winRowOff = wy * width
            val dstRowBase = y * width * 3

            for (x in 0 until width) {
                val centerIdx = winRowOff + x
                val centerD = depthWin[centerIdx]
                val centerCoc = cocWin[centerIdx]
                val centerLinBase = centerIdx * 3
                val centerR = linWin[centerLinBase]
                val centerG = linWin[centerLinBase + 1]
                val centerB = linWin[centerLinBase + 2]
                val dstBase = dstRowBase + x * 3

                var sumR = centerR
                var sumG = centerG
                var sumB = centerB
                var sumW = 1f

                if (centerCoc < 0.35f) {
                    // Center is in focus: keep sharp against background; accept only closer out-of-focus foreground bleed.
                    if (centerD < 0.99f) {
                        for (t in 0 until tapCount) {
                            val sx = (x + tapDx[t] * maxRf).roundToInt().coerceIn(0, width - 1)
                            val sy = (y + tapDy[t] * maxRf).roundToInt().coerceIn(winStart, winEnd - 1)
                            val nIdx = (sy - winStart) * width + sx
                            val dN = depthWin[nIdx]
                            if (dN > centerD + DEPTH_OCCLUSION_EPS) {
                                val cocN = cocWin[nIdx]
                                val adx = abs(sx - x).coerceAtMost(MAX_KERNEL_RADIUS_PX)
                                val ady = abs(sy - y).coerceAtMost(MAX_KERNEL_RADIUS_PX)
                                val dist = DIST_LUT[adx * DIST_STRIDE + ady]
                                if (cocN >= dist - 0.5f && cocN > 0.5f) {
                                    val w = unitSmoothstep(dist, cocN) * 0.85f
                                    if (w > 0f) {
                                        val nLinBase = nIdx * 3
                                        sumR += linWin[nLinBase] * w
                                        sumG += linWin[nLinBase + 1] * w
                                        sumB += linWin[nLinBase + 2] * w
                                        sumW += w
                                    }
                                }
                            }
                        }
                    }
                } else {
                    for (t in 0 until tapCount) {
                        val sx = (x + tapDx[t] * centerCoc).roundToInt().coerceIn(0, width - 1)
                        val sy = (y + tapDy[t] * centerCoc).roundToInt().coerceIn(winStart, winEnd - 1)
                        val nIdx = (sy - winStart) * width + sx
                        val dN = depthWin[nIdx]
                        val cocN = cocWin[nIdx]
                        val adx = abs(sx - x).coerceAtMost(MAX_KERNEL_RADIUS_PX)
                        val ady = abs(sy - y).coerceAtMost(MAX_KERNEL_RADIUS_PX)
                        val dist = DIST_LUT[adx * DIST_STRIDE + ady]

                        val w = when {
                            dN > centerD + DEPTH_OCCLUSION_EPS -> {
                                // Neighbor is closer foreground: allow only if foreground itself is blurred enough to reach center
                                if (cocN > 0.5f && cocN >= dist - 0.5f) {
                                    unitSmoothstep(dist, cocN)
                                } else {
                                    0f
                                }
                            }
                            dN < centerD - DEPTH_OCCLUSION_EPS -> {
                                // Neighbor is farther background: allow only when center itself is significantly blurred
                                if (centerCoc >= 0.75f && centerCoc >= dist - 0.5f) {
                                    unitSmoothstep(dist, centerCoc) * 0.65f
                                } else {
                                    0f
                                }
                            }
                            else -> {
                                val effCoc = max(centerCoc, cocN)
                                if (effCoc < 0.5f) 0f else unitSmoothstep(dist, effCoc)
                            }
                        }

                        if (w > 0f) {
                            val nLinBase = nIdx * 3
                            sumR += linWin[nLinBase] * w
                            sumG += linWin[nLinBase + 1] * w
                            sumB += linWin[nLinBase + 2] * w
                            sumW += w
                        }
                    }
                }

                val invW = 1f / sumW.coerceAtLeast(1e-5f)
                dstRgb[dstBase] = AdjustmentMath.linearToSrgbExtended((sumR * invW).coerceAtLeast(0f)).coerceIn(0f, 1f)
                dstRgb[dstBase + 1] = AdjustmentMath.linearToSrgbExtended((sumG * invW).coerceAtLeast(0f)).coerceIn(0f, 1f)
                dstRgb[dstBase + 2] = AdjustmentMath.linearToSrgbExtended((sumB * invW).coerceAtLeast(0f)).coerceIn(0f, 1f)
            }
        }
    }

    private fun applyHalfResBokehRows(
        linWin: FloatArray,
        depthWin: FloatArray,
        cocWin: FloatArray,
        dstRgb: FloatArray,
        width: Int,
        safeStart: Int,
        safeEnd: Int,
        winStart: Int,
        winRows: Int,
        interiorStartRow: Int,
        globalStartRow: Int,
        fullImageHeight: Int,
        maxRf: Float,
        taps: TapTable,
        bufferPool: PreviewBufferPool?,
    ) {
        val halfW = (width + 1) ushr 1
        val globalWinStart = (globalStartRow + (winStart - interiorStartRow)).coerceIn(0, fullImageHeight - 1)
        val globalWinEnd = (globalStartRow + (winStart + winRows - 1 - interiorStartRow)).coerceIn(0, fullImageHeight - 1)
        val halfGlobalStart = globalWinStart ushr 1
        val halfGlobalEnd = globalWinEnd ushr 1
        val halfWinRows = (halfGlobalEnd - halfGlobalStart + 1).coerceAtLeast(1)
        val halfWinPixels = halfWinRows * halfW

        val safeStartGlobal = (globalStartRow + (safeStart - interiorStartRow)).coerceIn(0, fullImageHeight - 1)
        val safeEndGlobal = (globalStartRow + (safeEnd - 1 - interiorStartRow)).coerceIn(0, fullImageHeight - 1)
        val outHalfGlobalStart = (max(0, safeStartGlobal - 1) ushr 1).coerceIn(halfGlobalStart, halfGlobalEnd)
        val outHalfGlobalEnd = (min(fullImageHeight - 1, safeEndGlobal + 1) ushr 1).coerceIn(outHalfGlobalStart, halfGlobalEnd)
        val outHalfRows = outHalfGlobalEnd - outHalfGlobalStart + 1

        val halfLin = bufferPool?.borrowFloatArray(halfWinPixels * 3) ?: FloatArray(halfWinPixels * 3)
        val halfDepth = bufferPool?.borrowFloatArray(halfWinPixels) ?: FloatArray(halfWinPixels)
        val halfCoc = bufferPool?.borrowFloatArray(halfWinPixels) ?: FloatArray(halfWinPixels)
        val halfOut = bufferPool?.borrowFloatArray(outHalfRows * halfW * 3) ?: FloatArray(outHalfRows * halfW * 3)

        try {
            // 1. Downsample global 2x2 blocks identically across all export strips
            for (hy in 0 until halfWinRows) {
                val hyGlobal = halfGlobalStart + hy
                val gy0 = (hyGlobal shl 1).coerceIn(globalWinStart, globalWinEnd)
                val gy1 = (gy0 + 1).coerceIn(globalWinStart, globalWinEnd)
                val wy0 = (gy0 - globalWinStart).coerceIn(0, winRows - 1)
                val wy1 = (gy1 - globalWinStart).coerceIn(0, winRows - 1)
                val row0Off = wy0 * width
                val row1Off = wy1 * width
                val hRowOff = hy * halfW

                for (hx in 0 until halfW) {
                    val x0 = (hx shl 1).coerceAtMost(width - 1)
                    val x1 = (x0 + 1).coerceAtMost(width - 1)
                    val p00 = row0Off + x0
                    val p10 = row0Off + x1
                    val p01 = row1Off + x0
                    val p11 = row1Off + x1

                    val b00 = p00 * 3
                    val b10 = p10 * 3
                    val b01 = p01 * 3
                    val b11 = p11 * 3
                    val hBase = (hRowOff + hx) * 3

                    halfLin[hBase] = (linWin[b00] + linWin[b10] + linWin[b01] + linWin[b11]) * 0.25f
                    halfLin[hBase + 1] = (linWin[b00 + 1] + linWin[b10 + 1] + linWin[b01 + 1] + linWin[b11 + 1]) * 0.25f
                    halfLin[hBase + 2] = (linWin[b00 + 2] + linWin[b10 + 2] + linWin[b01 + 2] + linWin[b11 + 2]) * 0.25f

                    val maxD = max(max(depthWin[p00], depthWin[p10]), max(depthWin[p01], depthWin[p11]))
                    val minCoc = min(min(cocWin[p00], cocWin[p10]), min(cocWin[p01], cocWin[p11]))
                    val avgCoc = (cocWin[p00] + cocWin[p10] + cocWin[p01] + cocWin[p11]) * 0.25f
                    halfDepth[hRowOff + hx] = maxD
                    halfCoc[hRowOff + hx] = if (minCoc < 0.35f) avgCoc * 0.5f else avgCoc
                }
            }

            // 2. Gather at 1/2 resolution (4x fewer gather pixels)
            val tapDx = taps.dx
            val tapDy = taps.dy
            val tapCount = taps.count
            val halfMaxRf = (maxRf * 0.5f).coerceAtLeast(0.75f)
            val maxHalfY = halfWinRows - 1
            val maxHalfX = halfW - 1

            for (outHy in 0 until outHalfRows) {
                val hy = (outHalfGlobalStart + outHy) - halfGlobalStart
                val hRowOff = hy * halfW
                val outRowBase = outHy * halfW * 3

                for (hx in 0 until halfW) {
                    val cIdx = hRowOff + hx
                    val centerD = halfDepth[cIdx]
                    val centerHalfCoc = halfCoc[cIdx] * 0.5f
                    val cBase = cIdx * 3
                    var sumR = halfLin[cBase]
                    var sumG = halfLin[cBase + 1]
                    var sumB = halfLin[cBase + 2]
                    var sumW = 1f

                    if (centerHalfCoc < 0.2f) {
                        if (centerD < 0.99f) {
                            for (t in 0 until tapCount) {
                                val sx = (hx + tapDx[t] * halfMaxRf).roundToInt().coerceIn(0, maxHalfX)
                                val sy = (hy + tapDy[t] * halfMaxRf).roundToInt().coerceIn(0, maxHalfY)
                                val nIdx = sy * halfW + sx
                                val dN = halfDepth[nIdx]
                                if (dN > centerD + DEPTH_OCCLUSION_EPS) {
                                    val cocN = halfCoc[nIdx] * 0.5f
                                    val dist = hypot((sx - hx).toFloat(), (sy - hy).toFloat())
                                    if (cocN >= dist - 0.5f && cocN > 0.25f) {
                                        val w = unitSmoothstep(dist, cocN) * 0.85f
                                        if (w > 0f) {
                                            val nBase = nIdx * 3
                                            sumR += halfLin[nBase] * w
                                            sumG += halfLin[nBase + 1] * w
                                            sumB += halfLin[nBase + 2] * w
                                            sumW += w
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        for (t in 0 until tapCount) {
                            val sx = (hx + tapDx[t] * centerHalfCoc).roundToInt().coerceIn(0, maxHalfX)
                            val sy = (hy + tapDy[t] * centerHalfCoc).roundToInt().coerceIn(0, maxHalfY)
                            val nIdx = sy * halfW + sx
                            val dN = halfDepth[nIdx]
                            val cocN = halfCoc[nIdx] * 0.5f
                            val dist = hypot((sx - hx).toFloat(), (sy - hy).toFloat())

                            val w = when {
                                dN > centerD + DEPTH_OCCLUSION_EPS -> {
                                    if (cocN > 0.25f && cocN >= dist - 0.5f) unitSmoothstep(dist, cocN) else 0f
                                }
                                dN < centerD - DEPTH_OCCLUSION_EPS -> {
                                    if (centerHalfCoc >= 0.4f && centerHalfCoc >= dist - 0.5f) {
                                        unitSmoothstep(dist, centerHalfCoc) * 0.65f
                                    } else {
                                        0f
                                    }
                                }
                                else -> {
                                    val effCoc = max(centerHalfCoc, cocN)
                                    if (effCoc < 0.25f) 0f else unitSmoothstep(dist, effCoc)
                                }
                            }

                            if (w > 0f) {
                                val nBase = nIdx * 3
                                sumR += halfLin[nBase] * w
                                sumG += halfLin[nBase + 1] * w
                                sumB += halfLin[nBase + 2] * w
                                sumW += w
                            }
                        }
                    }

                    val invW = 1f / sumW.coerceAtLeast(1e-5f)
                    val outBase = outRowBase + hx * 3
                    halfOut[outBase] = sumR * invW
                    halfOut[outBase + 1] = sumG * invW
                    halfOut[outBase + 2] = sumB * invW
                }
            }

            // 3. Bilinear upsample + smooth full-res sharp-subject composite
            for (y in safeStart until safeEnd) {
                val wy = y - winStart
                val winRowOff = wy * width
                val dstRowBase = y * width * 3
                val globalY = (globalStartRow + (y - interiorStartRow)).coerceIn(0, fullImageHeight - 1)
                val hyF = ((globalY - 0.5f) * 0.5f).coerceIn(
                    outHalfGlobalStart.toFloat(),
                    outHalfGlobalEnd.toFloat(),
                )
                val hy0Global = hyF.toInt().coerceIn(outHalfGlobalStart, outHalfGlobalEnd)
                val hy1Global = (hy0Global + 1).coerceIn(outHalfGlobalStart, outHalfGlobalEnd)
                val ty = hyF - hy0Global
                val oneMinusTy = 1f - ty
                val outRow0 = (hy0Global - outHalfGlobalStart) * halfW
                val outRow1 = (hy1Global - outHalfGlobalStart) * halfW

                for (x in 0 until width) {
                    val centerIdx = winRowOff + x
                    val centerCoc = cocWin[centerIdx]
                    val centerLinBase = centerIdx * 3
                    val sharpR = linWin[centerLinBase]
                    val sharpG = linWin[centerLinBase + 1]
                    val sharpB = linWin[centerLinBase + 2]
                    val dstBase = dstRowBase + x * 3

                    if (centerCoc < 0.35f) {
                        dstRgb[dstBase] = AdjustmentMath.linearToSrgbExtended(sharpR.coerceAtLeast(0f)).coerceIn(0f, 1f)
                        dstRgb[dstBase + 1] = AdjustmentMath.linearToSrgbExtended(sharpG.coerceAtLeast(0f)).coerceIn(0f, 1f)
                        dstRgb[dstBase + 2] = AdjustmentMath.linearToSrgbExtended(sharpB.coerceAtLeast(0f)).coerceIn(0f, 1f)
                    } else {
                        val hxF = ((x - 0.5f) * 0.5f).coerceIn(0f, maxHalfX.toFloat())
                        val hx0 = hxF.toInt().coerceIn(0, maxHalfX)
                        val hx1 = (hx0 + 1).coerceIn(0, maxHalfX)
                        val tx = hxF - hx0
                        val oneMinusTx = 1f - tx

                        val w00 = oneMinusTx * oneMinusTy
                        val w10 = tx * oneMinusTy
                        val w01 = oneMinusTx * ty
                        val w11 = tx * ty

                        val i00 = (outRow0 + hx0) * 3
                        val i10 = (outRow0 + hx1) * 3
                        val i01 = (outRow1 + hx0) * 3
                        val i11 = (outRow1 + hx1) * 3

                        val blurR = halfOut[i00] * w00 + halfOut[i10] * w10 + halfOut[i01] * w01 + halfOut[i11] * w11
                        val blurG = halfOut[i00 + 1] * w00 + halfOut[i10 + 1] * w10 + halfOut[i01 + 1] * w01 + halfOut[i11 + 1] * w11
                        val blurB = halfOut[i00 + 2] * w00 + halfOut[i10 + 2] * w10 + halfOut[i01 + 2] * w01 + halfOut[i11 + 2] * w11

                        val blend = if (centerCoc >= 1.25f) {
                            1f
                        } else {
                            val t = ((centerCoc - 0.35f) / 0.90f).coerceIn(0f, 1f)
                            t * t * (3f - 2f * t)
                        }
                        val outR = sharpR + (blurR - sharpR) * blend
                        val outG = sharpG + (blurG - sharpG) * blend
                        val outB = sharpB + (blurB - sharpB) * blend

                        dstRgb[dstBase] = AdjustmentMath.linearToSrgbExtended(outR.coerceAtLeast(0f)).coerceIn(0f, 1f)
                        dstRgb[dstBase + 1] = AdjustmentMath.linearToSrgbExtended(outG.coerceAtLeast(0f)).coerceIn(0f, 1f)
                        dstRgb[dstBase + 2] = AdjustmentMath.linearToSrgbExtended(outB.coerceAtLeast(0f)).coerceIn(0f, 1f)
                    }
                }
            }
        } finally {
            bufferPool?.returnFloatArray(halfLin)
            bufferPool?.returnFloatArray(halfDepth)
            bufferPool?.returnFloatArray(halfCoc)
            bufferPool?.returnFloatArray(halfOut)
        }
    }

    private fun buildTapTable(sides: Int): TapTable {
        val ringFractions = floatArrayOf(0.34f, 0.67f, 1.0f)
        val ringCounts = intArrayOf(8, 12, 16)
        val total = ringCounts.sum()
        val dx = FloatArray(total)
        val dy = FloatArray(total)
        var idx = 0

        for (rIdx in ringFractions.indices) {
            val rFrac = ringFractions[rIdx]
            val count = ringCounts[rIdx]
            val phaseOffset = if (rIdx == 1) PI.toFloat() / count.toFloat() else 0f
            for (k in 0 until count) {
                val theta = (2f * PI.toFloat() * k / count.toFloat()) + phaseOffset
                val polygonScale = if (sides >= 3) {
                    val sector = (2f * PI.toFloat()) / sides.toFloat()
                    val halfSector = sector * 0.5f
                    val modAngle = ((theta % sector) + sector) % sector - halfSector
                    (cos(halfSector) / cos(modAngle).coerceAtLeast(0.25f)).coerceIn(0.6f, 1f)
                } else {
                    1f
                }
                val r = rFrac * polygonScale
                dx[idx] = r * cos(theta)
                dy[idx] = r * sin(theta)
                idx++
            }
        }
        return TapTable(dx, dy)
    }

    private inline fun unitSmoothstep(dist: Float, x: Float): Float {
        val t = (x - dist + 0.5f).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private const val HALF_RES_HALO_PADDING = 4
}
