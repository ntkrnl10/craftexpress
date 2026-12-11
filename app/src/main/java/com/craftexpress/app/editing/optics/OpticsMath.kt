package com.craftexpress.app.editing.optics

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.detail.DetailMath
import com.craftexpress.app.editing.pipeline.OutputQuantizer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin non-destructive optics math (Brown–Conrady radial distortion with
 * inscribed auto-scale, combined single-resample radial lateral CA alignment,
 * high-contrast purple/green edge defringing, and uncropped optical vignette)
 * matching CraftExpress's AGSL optics shader passes.
 */
object OpticsMath {

    private const val PARALLEL_PIXEL_THRESHOLD = 65_536
    private const val INV_255 = 1f / 255f

    data class DistortionParams(
        val k1: Float,
        val k2: Float,
        val sx: Float,
        val sy: Float,
        val inscribedScale: Float,
    )

    fun computeDistortionParams(
        width: Int,
        height: Int,
        distortion: Float,
    ): DistortionParams {
        val w = width.coerceAtLeast(1).toFloat()
        val h = height.coerceAtLeast(1).toFloat()
        val diag = hypot(w, h)
        val sx = w / diag
        val sy = h / diag
        val d = (distortion.coerceIn(OpticsAdjustments.MIN_SIGNED, OpticsAdjustments.MAX_SIGNED) / 100f)

        val k1 = -0.22f * d
        val k2 = -0.04f * d
        val inscribedScale = when {
            d > 0f -> {
                val rMin = min(sx, sy)
                val rMin2 = rMin * rMin
                val gMin = 1f + k1 * rMin2 + k2 * rMin2 * rMin2
                1f / max(gMin, 1e-4f)
            }
            d < 0f -> {
                val gCorner = 1f + k1 + k2
                1f / max(gCorner, 1e-4f)
            }
            else -> 1f
        }

        return DistortionParams(
            k1 = k1,
            k2 = k2,
            sx = sx,
            sy = sy,
            inscribedScale = inscribedScale,
        )
    }

    fun mapOutputToSourceUv(
        u: Float,
        v: Float,
        params: DistortionParams,
        outUv: FloatArray,
    ) {
        val du = u - 0.5f
        val dv = v - 0.5f
        val dx = du * 2f * params.sx
        val dy = dv * 2f * params.sy
        val r2 = dx * dx + dy * dy
        val factor = params.inscribedScale * (1f + params.k1 * r2 + params.k2 * r2 * r2)
        outUv[0] = (0.5f + du * factor).coerceIn(0f, 1f)
        outUv[1] = (0.5f + dv * factor).coerceIn(0f, 1f)
    }

    fun mapOutputToSourceUvRaw(
        u: Float,
        v: Float,
        params: DistortionParams,
        outUv: FloatArray,
    ) {
        val du = u - 0.5f
        val dv = v - 0.5f
        val dx = du * 2f * params.sx
        val dy = dv * 2f * params.sy
        val r2 = dx * dx + dy * dy
        val factor = params.inscribedScale * (1f + params.k1 * r2 + params.k2 * r2 * r2)
        outUv[0] = 0.5f + du * factor
        outUv[1] = 0.5f + dv * factor
    }

    fun computeDefringeStepPx(resolutionScale: Float): Float =
        (1.25f * resolutionScale.coerceIn(DetailMath.MIN_RESOLUTION_SCALE, DetailMath.MAX_RESOLUTION_SCALE))
            .coerceIn(1f, 4f)

    fun computeDefringeHaloRows(
        optics: OpticsAdjustments,
        resolutionScale: Float,
    ): Int {
        val valid = optics.validated()
        if (!valid.hasActiveDefringe) return 0
        return computeDefringeStepPx(resolutionScale).roundToInt().coerceAtLeast(1)
    }

    fun computeRequiredSourceRowRange(
        outRowStart: Int,
        outRowEndExclusive: Int,
        width: Int,
        height: Int,
        optics: OpticsAdjustments,
        resolutionScale: Float,
    ): IntRange {
        val safeStart = outRowStart.coerceIn(0, height)
        val safeEnd = outRowEndExclusive.coerceIn(safeStart, height)
        if (safeStart >= safeEnd) return 0 until 0

        val valid = optics.validated()
        val caMargin = if (valid.hasChromaticAberration && valid.defringeAmount > 0f) {
            ceil(2.0f * resolutionScale).toInt() + 2
        } else {
            2
        }

        if (!valid.hasDistortion) {
            val minRow = (safeStart - caMargin).coerceIn(0, height - 1)
            val maxRow = ((safeEnd - 1) + caMargin).coerceIn(0, height - 1)
            return minRow..maxRow
        }

        val params = computeDistortionParams(width, height, valid.distortion)
        val uv = FloatArray(2)
        var minSrcY = Float.POSITIVE_INFINITY
        var maxSrcY = Float.NEGATIVE_INFINITY

        val checkRows = intArrayOf(safeStart, safeEnd - 1)
        val sampleUs = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        for (y in checkRows) {
            val v = (y + 0.5f) / height.toFloat()
            for (u in sampleUs) {
                mapOutputToSourceUv(u, v, params, uv)
                val srcY = (uv[1] * height.toFloat() - 0.5f).coerceIn(0f, (height - 1).toFloat())
                if (srcY < minSrcY) minSrcY = srcY
                if (srcY > maxSrcY) maxSrcY = srcY
            }
        }

        val minRow = (floor(minSrcY).toInt() - caMargin).coerceIn(0, height - 1)
        val maxRow = (ceil(maxSrcY).toInt() + caMargin).coerceIn(0, height - 1)
        return minRow..maxRow
    }

    fun applyOpticsWarpRows(
        sourceSliceArgb: IntArray,
        sourceSliceStartRow: Int,
        sourceSliceRows: Int,
        dstRgb: FloatArray,
        dstAlpha: FloatArray,
        width: Int,
        fullHeight: Int,
        outRowStart: Int,
        outRowEndExclusive: Int,
        dstRowOffset: Int,
        optics: OpticsAdjustments,
        workingColorSpace: WorkingColorSpace,
        resolutionScale: Float,
    ) {
        val valid = optics.validated()
        val hasDistortion = valid.hasDistortion
        val hasCa = valid.hasChromaticAberration && valid.defringeAmount > 0f
        val hasLensVignette = valid.hasLensVignette
        val params = computeDistortionParams(
            width = width,
            height = fullHeight,
            distortion = if (hasDistortion) valid.distortion else 0f,
        )
        val allowExtendedRange = workingColorSpace == WorkingColorSpace.DISPLAY_P3
        val lumaR = workingColorSpace.lumaR
        val lumaG = workingColorSpace.lumaG
        val lumaB = workingColorSpace.lumaB
        val defringeNorm = valid.defringeAmount / 100f
        val vNorm = (valid.lensVignette / 100f).coerceIn(-1f, 1f)
        val scaleRes = resolutionScale.coerceIn(DetailMath.MIN_RESOLUTION_SCALE, DetailMath.MAX_RESOLUTION_SCALE)

        val uv = FloatArray(2)
        val sampleC = FloatArray(4)
        val sampleIn = FloatArray(4)
        val sampleOut = FloatArray(4)
        val invW = 1f / width.coerceAtLeast(1).toFloat()
        val invH = 1f / fullHeight.coerceAtLeast(1).toFloat()
        val maxSrcX = (width - 1).coerceAtLeast(0).toFloat()
        val maxSrcY = (fullHeight - 1).coerceAtLeast(0).toFloat()

        for (y in outRowStart until outRowEndExclusive) {
            val v = (y + 0.5f) * invH
            val dv = v - 0.5f
            val dstRow = dstRowOffset + (y - outRowStart)
            val dstPixelOffset = dstRow * width

            for (x in 0 until width) {
                val u = (x + 0.5f) * invW
                val du = u - 0.5f
                val dx = du * 2f * params.sx
                val dy = dv * 2f * params.sy
                val r2 = dx * dx + dy * dy

                val srcX: Float
                val srcY: Float
                if (hasDistortion) {
                    mapOutputToSourceUv(u, v, params, uv)
                    srcX = (uv[0] * width.toFloat() - 0.5f).coerceIn(0f, maxSrcX)
                    srcY = (uv[1] * fullHeight.toFloat() - 0.5f).coerceIn(0f, maxSrcY)
                } else {
                    srcX = x.toFloat()
                    srcY = y.toFloat()
                }

                bilinearSampleSlice(
                    sliceArgb = sourceSliceArgb,
                    sliceStartRow = sourceSliceStartRow,
                    sliceRows = sourceSliceRows,
                    width = width,
                    xCoord = srcX,
                    yCoord = srcY,
                    outRgba = sampleC,
                )

                var r = sampleC[0]
                var g = sampleC[1]
                var b = sampleC[2]
                val a = sampleC[3]

                if (hasCa && r2 > 1e-8f) {
                    val radialDist = sqrt(r2)
                    val invR = 1f / radialDist
                    val rx = dx * invR
                    val ry = dy * invR
                    val stepPx = (0.75f + 1.15f * radialDist) * scaleRes

                    val inX = (srcX - rx * stepPx).coerceIn(0f, maxSrcX)
                    val inY = (srcY - ry * stepPx).coerceIn(0f, maxSrcY)
                    val outX = (srcX + rx * stepPx).coerceIn(0f, maxSrcX)
                    val outY = (srcY + ry * stepPx).coerceIn(0f, maxSrcY)

                    bilinearSampleSlice(
                        sliceArgb = sourceSliceArgb,
                        sliceStartRow = sourceSliceStartRow,
                        sliceRows = sourceSliceRows,
                        width = width,
                        xCoord = inX,
                        yCoord = inY,
                        outRgba = sampleIn,
                    )
                    bilinearSampleSlice(
                        sliceArgb = sourceSliceArgb,
                        sliceStartRow = sourceSliceStartRow,
                        sliceRows = sourceSliceRows,
                        width = width,
                        xCoord = outX,
                        yCoord = outY,
                        outRgba = sampleOut,
                    )

                    val radialEdge = abs(sampleOut[1] - sampleIn[1])
                    val edgeWeight = smoothstep(0.08f, 0.30f, radialEdge) * defringeNorm
                    if (edgeWeight > 0f) {
                        val dRc = r - g
                        val dRin = sampleIn[0] - sampleIn[1]
                        val dRout = sampleOut[0] - sampleOut[1]
                        val minDr = min(dRin, dRout)
                        val maxDr = max(dRin, dRout)
                        val targetDr = dRc.coerceIn(minDr, maxDr)

                        val dBc = b - g
                        val dBin = sampleIn[2] - sampleIn[1]
                        val dBout = sampleOut[2] - sampleOut[1]
                        val minDb = min(dBin, dBout)
                        val maxDb = max(dBin, dBout)
                        val targetDb = dBc.coerceIn(minDb, maxDb)

                        r += (g + targetDr - r) * edgeWeight
                        b += (g + targetDb - b) * edgeWeight
                    }
                }

                if (hasLensVignette) {
                    val r2c = r2.coerceIn(0f, 1f)
                    val falloff = r2c * (0.60f + 0.40f * r2c)
                    if (vNorm > 0f) {
                        val baseGain = 2f.pow(vNorm * 1.15f * falloff)
                        val lum = (lumaR * r + lumaG * g + lumaB * b).coerceIn(0f, 1f)
                        val shoulder = smoothstep(0.65f, 1.0f, lum)
                        val invGain = 1f / max(baseGain, 1f)
                        val lR = r * baseGain
                        val sR = 1f - (1f - r) * invGain
                        val lG = g * baseGain
                        val sG = 1f - (1f - g) * invGain
                        val lB = b * baseGain
                        val sB = 1f - (1f - b) * invGain
                        r = lR + (sR - lR) * shoulder
                        g = lG + (sG - lG) * shoulder
                        b = lB + (sB - lB) * shoulder
                    } else if (vNorm < 0f) {
                        val darkGain = 2f.pow(vNorm * 1.35f * falloff)
                        r *= darkGain
                        g *= darkGain
                        b *= darkGain
                    }
                }

                if (allowExtendedRange) {
                    r = r.coerceIn(-0.75f, 1.35f)
                    g = g.coerceIn(-0.75f, 1.35f)
                    b = b.coerceIn(-0.75f, 1.35f)
                } else {
                    r = r.coerceIn(0f, 1f)
                    g = g.coerceIn(0f, 1f)
                    b = b.coerceIn(0f, 1f)
                }

                val outIdx = dstPixelOffset + x
                val rgbIdx = outIdx * 3
                dstRgb[rgbIdx] = r
                dstRgb[rgbIdx + 1] = g
                dstRgb[rgbIdx + 2] = b
                dstAlpha[outIdx] = a
            }
        }
    }

    fun applyDefringeRows(
        srcRgb: FloatArray,
        dstRgb: FloatArray,
        width: Int,
        bufferRows: Int,
        startRow: Int,
        endRowExclusive: Int,
        optics: OpticsAdjustments,
        workingColorSpace: WorkingColorSpace,
        resolutionScale: Float,
    ) {
        val valid = optics.validated()
        if (!valid.hasActiveDefringe) return

        val step = computeDefringeStepPx(resolutionScale).roundToInt().coerceAtLeast(1)
        val defringeNorm = valid.defringeAmount / 100f
        val lumaR = workingColorSpace.lumaR
        val lumaG = workingColorSpace.lumaG
        val lumaB = workingColorSpace.lumaB
        val allowExtendedRange = workingColorSpace == WorkingColorSpace.DISPLAY_P3

        val safeStart = startRow.coerceIn(0, bufferRows)
        val safeEnd = endRowExclusive.coerceIn(safeStart, bufferRows)

        for (y in safeStart until safeEnd) {
            val rowOffset = y * width
            val yUp = (y - step).coerceAtLeast(0)
            val yDn = (y + step).coerceAtMost(bufferRows - 1)

            for (x in 0 until width) {
                val xLt = (x - step).coerceAtLeast(0)
                val xRt = (x + step).coerceAtMost(width - 1)

                val centerIdx = (rowOffset + x) * 3
                val rawR = srcRgb[centerIdx]
                val rawG = srcRgb[centerIdx + 1]
                val rawB = srcRgb[centerIdx + 2]

                val baseR = rawR.coerceIn(0f, 1f)
                val baseG = rawG.coerceIn(0f, 1f)
                val baseB = rawB.coerceIn(0f, 1f)
                val extR = rawR - baseR
                val extG = rawG - baseG
                val extB = rawB - baseB

                val purpleExcess = min(baseR, baseB) - baseG
                val greenExcess = baseG - max(baseR, baseB)
                val purpleW = smoothstep(0.04f, 0.22f, purpleExcess)
                val greenW = smoothstep(0.04f, 0.22f, greenExcess)
                val fringeW = max(purpleW, greenW)

                if (fringeW <= 0f) {
                    dstRgb[centerIdx] = rawR
                    dstRgb[centerIdx + 1] = rawG
                    dstRgb[centerIdx + 2] = rawB
                    continue
                }

                var minY = 1f
                var maxY = 0f
                val ys = intArrayOf(yUp, y, yDn)
                val xs = intArrayOf(xLt, x, xRt)
                for (sy in ys) {
                    val syOffset = sy * width
                    for (sx in xs) {
                        val sIdx = (syOffset + sx) * 3
                        val yr = lumaR * srcRgb[sIdx].coerceIn(0f, 1f) +
                            lumaG * srcRgb[sIdx + 1].coerceIn(0f, 1f) +
                            lumaB * srcRgb[sIdx + 2].coerceIn(0f, 1f)
                        if (yr < minY) minY = yr
                        if (yr > maxY) maxY = yr
                    }
                }

                val lumaContrast = maxY - minY
                val edgeGate = smoothstep(0.16f, 0.42f, lumaContrast)
                val brightGuard = smoothstep(0.35f, 0.65f, maxY)
                val strength = defringeNorm * edgeGate * brightGuard * fringeW * 0.92f

                if (strength <= 0f) {
                    dstRgb[centerIdx] = rawR
                    dstRgb[centerIdx + 1] = rawG
                    dstRgb[centerIdx + 2] = rawB
                } else {
                    val lumaC = lumaR * baseR + lumaG * baseG + lumaB * baseB
                    val outR = baseR + (lumaC - baseR) * strength + extR
                    val outG = baseG + (lumaC - baseG) * strength + extG
                    val outB = baseB + (lumaC - baseB) * strength + extB
                    if (allowExtendedRange) {
                        dstRgb[centerIdx] = outR.coerceIn(-0.75f, 1.35f)
                        dstRgb[centerIdx + 1] = outG.coerceIn(-0.75f, 1.35f)
                        dstRgb[centerIdx + 2] = outB.coerceIn(-0.75f, 1.35f)
                    } else {
                        dstRgb[centerIdx] = outR.coerceIn(0f, 1f)
                        dstRgb[centerIdx + 1] = outG.coerceIn(0f, 1f)
                        dstRgb[centerIdx + 2] = outB.coerceIn(0f, 1f)
                    }
                }
            }
        }
    }

    fun applyOpticsToArgbBuffer(
        source: IntArray,
        destination: IntArray,
        width: Int,
        height: Int,
        optics: OpticsAdjustments,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
    ) {
        val valid = optics.validated()
        val totalPixels = width * height
        require(source.size >= totalPixels && destination.size >= totalPixels) {
            "Source and destination buffers must hold at least $totalPixels pixels"
        }
        if (valid.isIdentity) {
            System.arraycopy(source, 0, destination, 0, totalPixels)
            return
        }

        val resolutionScale = DetailMath.computeResolutionScale(width, height)
        val warpRgb = FloatArray(totalPixels * 3)
        val warpAlpha = FloatArray(totalPixels)

        applyOpticsWarpRows(
            sourceSliceArgb = source,
            sourceSliceStartRow = 0,
            sourceSliceRows = height,
            dstRgb = warpRgb,
            dstAlpha = warpAlpha,
            width = width,
            fullHeight = height,
            outRowStart = 0,
            outRowEndExclusive = height,
            dstRowOffset = 0,
            optics = valid,
            workingColorSpace = workingColorSpace,
            resolutionScale = resolutionScale,
        )

        val finalRgb: FloatArray = if (valid.hasActiveDefringe) {
            FloatArray(totalPixels * 3).also { defringed ->
                applyDefringeRows(
                    srcRgb = warpRgb,
                    dstRgb = defringed,
                    width = width,
                    bufferRows = height,
                    startRow = 0,
                    endRowExclusive = height,
                    optics = valid,
                    workingColorSpace = workingColorSpace,
                    resolutionScale = resolutionScale,
                )
            }
        } else {
            warpRgb
        }

        quantizeRowsToArgb(
            rgb = finalRgb,
            alpha = warpAlpha,
            destinationArgb = destination,
            width = width,
            srcRowOffset = 0,
            dstRowOffset = 0,
            rowCount = height,
        )
    }

    suspend fun applyOpticsToArgbBufferParallel(
        source: IntArray,
        destination: IntArray,
        width: Int,
        height: Int,
        optics: OpticsAdjustments,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) {
        val valid = optics.validated()
        val totalPixels = width * height
        require(source.size >= totalPixels && destination.size >= totalPixels) {
            "Source and destination buffers must hold at least $totalPixels pixels"
        }
        if (valid.isIdentity) {
            System.arraycopy(source, 0, destination, 0, totalPixels)
            return
        }
        if (totalPixels < PARALLEL_PIXEL_THRESHOLD) {
            applyOpticsToArgbBuffer(source, destination, width, height, valid, workingColorSpace)
            return
        }

        val resolutionScale = DetailMath.computeResolutionScale(width, height)
        val warpRgb = FloatArray(totalPixels * 3)
        val warpAlpha = FloatArray(totalPixels)

        runRowParallel(0, height, dispatcher) { rStart, rEnd ->
            applyOpticsWarpRows(
                sourceSliceArgb = source,
                sourceSliceStartRow = 0,
                sourceSliceRows = height,
                dstRgb = warpRgb,
                dstAlpha = warpAlpha,
                width = width,
                fullHeight = height,
                outRowStart = rStart,
                outRowEndExclusive = rEnd,
                dstRowOffset = rStart,
                optics = valid,
                workingColorSpace = workingColorSpace,
                resolutionScale = resolutionScale,
            )
        }

        val finalRgb: FloatArray = if (valid.hasActiveDefringe) {
            FloatArray(totalPixels * 3).also { defringed ->
                runRowParallel(0, height, dispatcher) { rStart, rEnd ->
                    applyDefringeRows(
                        srcRgb = warpRgb,
                        dstRgb = defringed,
                        width = width,
                        bufferRows = height,
                        startRow = rStart,
                        endRowExclusive = rEnd,
                        optics = valid,
                        workingColorSpace = workingColorSpace,
                        resolutionScale = resolutionScale,
                    )
                }
            }
        } else {
            warpRgb
        }

        runRowParallel(0, height, dispatcher) { rStart, rEnd ->
            quantizeRowsToArgb(
                rgb = finalRgb,
                alpha = warpAlpha,
                destinationArgb = destination,
                width = width,
                srcRowOffset = rStart,
                dstRowOffset = rStart,
                rowCount = rEnd - rStart,
            )
        }
    }

    suspend fun processOpticsByStrips(
        width: Int,
        height: Int,
        optics: OpticsAdjustments,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        stripHeight: Int = DEFAULT_OPTICS_STRIP_HEIGHT,
        readSourceRows: (startRow: Int, rowCount: Int, buffer: IntArray) -> Unit,
        writeOutputRows: (startRow: Int, rowCount: Int, buffer: IntArray) -> Unit,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) {
        val valid = optics.validated()
        require(width > 0 && height > 0) { "Dimensions must be positive ($width x $height)" }
        require(stripHeight > 0) { "stripHeight must be positive" }

        val effectiveStrip = minOf(stripHeight, height)
        if (valid.isIdentity) {
            val copyBuf = IntArray(width * effectiveStrip)
            var y = 0
            while (y < height) {
                coroutineContext.ensureActive()
                val rows = minOf(effectiveStrip, height - y)
                readSourceRows(y, rows, copyBuf)
                writeOutputRows(y, rows, copyBuf)
                y += rows
            }
            return
        }

        val resolutionScale = DetailMath.computeResolutionScale(width, height)
        val defringeHalo = computeDefringeHaloRows(valid, resolutionScale)

        var sourceSliceBuf = IntArray(0)
        var warpRgb = FloatArray(0)
        var warpAlpha = FloatArray(0)
        var defringedRgb = FloatArray(0)
        val writeBuf = IntArray(width * effectiveStrip)

        var y = 0
        while (y < height) {
            coroutineContext.ensureActive()
            val rows = minOf(effectiveStrip, height - y)
            val warpStart = (y - defringeHalo).coerceAtLeast(0)
            val warpEnd = (y + rows + defringeHalo).coerceAtMost(height)
            val warpRows = warpEnd - warpStart

            val srcRange = computeRequiredSourceRowRange(
                outRowStart = warpStart,
                outRowEndExclusive = warpEnd,
                width = width,
                height = height,
                optics = valid,
                resolutionScale = resolutionScale,
            )
            val srcStart = srcRange.first
            val srcRows = srcRange.last - srcRange.first + 1
            if (sourceSliceBuf.size < srcRows * width) {
                sourceSliceBuf = IntArray(srcRows * width)
            }
            readSourceRows(srcStart, srcRows, sourceSliceBuf)

            if (warpRgb.size < warpRows * width * 3) {
                warpRgb = FloatArray(warpRows * width * 3)
            }
            if (warpAlpha.size < warpRows * width) {
                warpAlpha = FloatArray(warpRows * width)
            }

            if (warpRows * width >= PARALLEL_PIXEL_THRESHOLD) {
                runRowParallel(warpStart, warpEnd, dispatcher) { rStart, rEnd ->
                    applyOpticsWarpRows(
                        sourceSliceArgb = sourceSliceBuf,
                        sourceSliceStartRow = srcStart,
                        sourceSliceRows = srcRows,
                        dstRgb = warpRgb,
                        dstAlpha = warpAlpha,
                        width = width,
                        fullHeight = height,
                        outRowStart = rStart,
                        outRowEndExclusive = rEnd,
                        dstRowOffset = rStart - warpStart,
                        optics = valid,
                        workingColorSpace = workingColorSpace,
                        resolutionScale = resolutionScale,
                    )
                }
            } else {
                applyOpticsWarpRows(
                    sourceSliceArgb = sourceSliceBuf,
                    sourceSliceStartRow = srcStart,
                    sourceSliceRows = srcRows,
                    dstRgb = warpRgb,
                    dstAlpha = warpAlpha,
                    width = width,
                    fullHeight = height,
                    outRowStart = warpStart,
                    outRowEndExclusive = warpEnd,
                    dstRowOffset = 0,
                    optics = valid,
                    workingColorSpace = workingColorSpace,
                    resolutionScale = resolutionScale,
                )
            }

            val interiorOffsetInWarp = y - warpStart
            val finalRgb: FloatArray = if (valid.hasActiveDefringe) {
                if (defringedRgb.size < warpRows * width * 3) {
                    defringedRgb = FloatArray(warpRows * width * 3)
                }
                if (rows * width >= PARALLEL_PIXEL_THRESHOLD) {
                    runRowParallel(interiorOffsetInWarp, interiorOffsetInWarp + rows, dispatcher) { rStart, rEnd ->
                        applyDefringeRows(
                            srcRgb = warpRgb,
                            dstRgb = defringedRgb,
                            width = width,
                            bufferRows = warpRows,
                            startRow = rStart,
                            endRowExclusive = rEnd,
                            optics = valid,
                            workingColorSpace = workingColorSpace,
                            resolutionScale = resolutionScale,
                        )
                    }
                } else {
                    applyDefringeRows(
                        srcRgb = warpRgb,
                        dstRgb = defringedRgb,
                        width = width,
                        bufferRows = warpRows,
                        startRow = interiorOffsetInWarp,
                        endRowExclusive = interiorOffsetInWarp + rows,
                        optics = valid,
                        workingColorSpace = workingColorSpace,
                        resolutionScale = resolutionScale,
                    )
                }
                defringedRgb
            } else {
                warpRgb
            }

            quantizeRowsToArgb(
                rgb = finalRgb,
                alpha = warpAlpha,
                destinationArgb = writeBuf,
                width = width,
                srcRowOffset = interiorOffsetInWarp,
                dstRowOffset = 0,
                rowCount = rows,
            )

            writeOutputRows(y, rows, writeBuf)
            y += rows
        }
    }

    private fun bilinearSampleSlice(
        sliceArgb: IntArray,
        sliceStartRow: Int,
        sliceRows: Int,
        width: Int,
        xCoord: Float,
        yCoord: Float,
        outRgba: FloatArray,
    ) {
        val x0 = floor(xCoord).toInt().coerceIn(0, width - 1)
        val x1 = (x0 + 1).coerceAtMost(width - 1)
        val fx = (xCoord - x0.toFloat()).coerceIn(0f, 1f)

        val localY = yCoord - sliceStartRow.toFloat()
        val y0 = floor(localY).toInt().coerceIn(0, sliceRows - 1)
        val y1 = (y0 + 1).coerceAtMost(sliceRows - 1)
        val fy = (localY - y0.toFloat()).coerceIn(0f, 1f)

        val row0 = y0 * width
        val row1 = y1 * width
        val c00 = sliceArgb[row0 + x0]
        val c10 = sliceArgb[row0 + x1]
        val c01 = sliceArgb[row1 + x0]
        val c11 = sliceArgb[row1 + x1]

        val w00 = (1f - fx) * (1f - fy)
        val w10 = fx * (1f - fy)
        val w01 = (1f - fx) * fy
        val w11 = fx * fy

        val a = (
            ((c00 ushr 24) and 0xFF) * w00 +
                ((c10 ushr 24) and 0xFF) * w10 +
                ((c01 ushr 24) and 0xFF) * w01 +
                ((c11 ushr 24) and 0xFF) * w11
            ) * INV_255
        val r = (
            ((c00 ushr 16) and 0xFF) * w00 +
                ((c10 ushr 16) and 0xFF) * w10 +
                ((c01 ushr 16) and 0xFF) * w01 +
                ((c11 ushr 16) and 0xFF) * w11
            ) * INV_255
        val g = (
            ((c00 ushr 8) and 0xFF) * w00 +
                ((c10 ushr 8) and 0xFF) * w10 +
                ((c01 ushr 8) and 0xFF) * w01 +
                ((c11 ushr 8) and 0xFF) * w11
            ) * INV_255
        val b = (
            (c00 and 0xFF) * w00 +
                (c10 and 0xFF) * w10 +
                (c01 and 0xFF) * w01 +
                (c11 and 0xFF) * w11
            ) * INV_255

        outRgba[0] = r
        outRgba[1] = g
        outRgba[2] = b
        outRgba[3] = a
    }

    private fun quantizeRowsToArgb(
        rgb: FloatArray,
        alpha: FloatArray,
        destinationArgb: IntArray,
        width: Int,
        srcRowOffset: Int,
        dstRowOffset: Int,
        rowCount: Int,
    ) {
        for (row in 0 until rowCount) {
            val srcPixelBase = (srcRowOffset + row) * width
            val dstPixelBase = (dstRowOffset + row) * width
            for (x in 0 until width) {
                val srcPixelIdx = srcPixelBase + x
                val rgbIdx = srcPixelIdx * 3
                val outA = OutputQuantizer.quantizeChannel(alpha[srcPixelIdx], 0f)
                val outR = OutputQuantizer.quantizeChannel(rgb[rgbIdx], 0f)
                val outG = OutputQuantizer.quantizeChannel(rgb[rgbIdx + 1], 0f)
                val outB = OutputQuantizer.quantizeChannel(rgb[rgbIdx + 2], 0f)
                destinationArgb[dstPixelBase + x] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    private suspend fun runRowParallel(
        startRow: Int,
        endRowExclusive: Int,
        dispatcher: CoroutineDispatcher,
        block: (chunkStartRow: Int, chunkEndRowExclusive: Int) -> Unit,
    ) {
        val rowCount = endRowExclusive - startRow
        if (rowCount <= 1) {
            if (rowCount == 1) block(startRow, endRowExclusive)
            return
        }
        val workers = Runtime.getRuntime().availableProcessors().coerceIn(2, 4).coerceAtMost(rowCount)
        val chunkRows = (rowCount + workers - 1) / workers
        coroutineScope {
            (0 until workers).mapNotNull { workerIndex ->
                val s = startRow + workerIndex * chunkRows
                if (s >= endRowExclusive) {
                    null
                } else {
                    val e = minOf(s + chunkRows, endRowExclusive)
                    async(dispatcher) { block(s, e) }
                }
            }.awaitAll()
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    const val DEFAULT_OPTICS_STRIP_HEIGHT = 64
}
