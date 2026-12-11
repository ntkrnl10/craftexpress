package com.craftexpress.app.editing.curve

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin tone curve interpolation using Fritsch–Carlson monotone cubic
 * Hermite splines plus 256-entry composite LUT construction shared by CPU & AGSL.
 */
object ToneCurveMath {

    const val LUT_SIZE = 256

    class CompiledChannelCurve(
        val xs: FloatArray,
        val ys: FloatArray,
        val tangents: FloatArray,
        val isIdentity: Boolean,
    )

    class CompositeCurveLut(
        val r: FloatArray,
        val g: FloatArray,
        val b: FloatArray,
        val isIdentity: Boolean,
    )

    fun compileChannel(points: List<CurvePoint>): CompiledChannelCurve {
        val norm = ToneCurveAdjustments.normalizePoints(points)
        val n = norm.size
        val xs = FloatArray(n) { norm[it].x }
        val ys = FloatArray(n) { norm[it].y }
        val isIdentity = n == 2 && xs[0] == 0f && ys[0] == 0f && xs[1] == 1f && ys[1] == 1f

        val m = FloatArray(n)
        if (n == 2) {
            val slope = (ys[1] - ys[0]) / (xs[1] - xs[0]).coerceAtLeast(1e-5f)
            m[0] = slope
            m[1] = slope
            return CompiledChannelCurve(xs, ys, m, isIdentity)
        }

        val h = FloatArray(n - 1) { k -> (xs[k + 1] - xs[k]).coerceAtLeast(1e-5f) }
        val delta = FloatArray(n - 1) { k -> (ys[k + 1] - ys[k]) / h[k] }

        m[0] = delta[0]
        m[n - 1] = delta[n - 2]

        for (k in 1 until n - 1) {
            val dPrev = delta[k - 1]
            val dNext = delta[k]
            if (dPrev * dNext <= 0f) {
                m[k] = 0f
            } else {
                val w1 = 2f * h[k] + h[k - 1]
                val w2 = h[k] + 2f * h[k - 1]
                m[k] = (w1 + w2) / (w1 / dPrev + w2 / dNext)
            }
        }

        // Fritsch–Carlson monotonicity enforcement pass
        for (k in 0 until n - 1) {
            val dk = delta[k]
            if (abs(dk) < 1e-6f) {
                m[k] = 0f
                m[k + 1] = 0f
            } else {
                val alpha = (m[k] / dk).coerceAtLeast(0f)
                val beta = (m[k + 1] / dk).coerceAtLeast(0f)
                val sqSum = alpha * alpha + beta * beta
                if (sqSum > 9f) {
                    val tau = 3f / sqrt(sqSum)
                    m[k] = tau * alpha * dk
                    m[k + 1] = tau * beta * dk
                }
            }
        }

        return CompiledChannelCurve(xs, ys, m, isIdentity)
    }

    fun evaluate(
        curve: CompiledChannelCurve,
        x: Float,
    ): Float {
        if (curve.isIdentity) return x.coerceIn(0f, 1f)
        val clamped = x.coerceIn(0f, 1f)
        val xs = curve.xs
        val ys = curve.ys
        val last = xs.lastIndex

        if (clamped <= xs[0]) return ys[0].coerceIn(0f, 1f)
        if (clamped >= xs[last]) return ys[last].coerceIn(0f, 1f)

        var idx = 0
        for (k in 0 until last) {
            if (clamped <= xs[k + 1]) {
                idx = k
                break
            }
        }

        val h = (xs[idx + 1] - xs[idx]).coerceAtLeast(1e-5f)
        val t = ((clamped - xs[idx]) / h).coerceIn(0f, 1f)
        val t2 = t * t
        val t3 = t2 * t

        val h00 = 2f * t3 - 3f * t2 + 1f
        val h10 = t3 - 2f * t2 + t
        val h01 = -2f * t3 + 3f * t2
        val h11 = t3 - t2

        val y = h00 * ys[idx] +
            h10 * h * curve.tangents[idx] +
            h01 * ys[idx + 1] +
            h11 * h * curve.tangents[idx + 1]
        return y.coerceIn(0f, 1f)
    }

    fun buildCompositeLut(curves: ToneCurveAdjustments): CompositeCurveLut {
        val valid = curves.validated()
        if (valid.isIdentity) {
            val linear = FloatArray(LUT_SIZE) { it / 255f }
            return CompositeCurveLut(linear, linear, linear, isIdentity = true)
        }

        val masterCurve = compileChannel(valid.rgb)
        val redCurve = compileChannel(valid.red)
        val greenCurve = compileChannel(valid.green)
        val blueCurve = compileChannel(valid.blue)

        val rLut = FloatArray(LUT_SIZE)
        val gLut = FloatArray(LUT_SIZE)
        val bLut = FloatArray(LUT_SIZE)

        for (i in 0 until LUT_SIZE) {
            val x = i / 255f
            val masterY = evaluate(masterCurve, x)
            rLut[i] = evaluate(redCurve, masterY)
            gLut[i] = evaluate(greenCurve, masterY)
            bLut[i] = evaluate(blueCurve, masterY)
        }

        return CompositeCurveLut(
            r = rLut,
            g = gLut,
            b = bLut,
            isIdentity = false,
        )
    }

    /**
     * Evaluates a 256-entry LUT linearly while preserving out-of-gamut headroom (`< 0` or `> 1`)
     * for extended Display P3 GPU surfaces.
     */
    fun sampleLut(
        lut: FloatArray,
        value: Float,
    ): Float {
        val clamped = value.coerceIn(0f, 1f)
        val ext = value - clamped
        val pos = clamped * (LUT_SIZE - 1)
        val idx0 = pos.toInt().coerceIn(0, LUT_SIZE - 2)
        val frac = pos - idx0
        val base = lut[idx0] + (lut[idx0 + 1] - lut[idx0]) * frac
        return base + ext
    }

    /**
     * Packs [lut] into `ARGB_8888` integer pixels for binding to AGSL `uCurveLut`
     * via `RuntimeShader.setInputBuffer`.
     */
    fun packLutToArgbPixels(
        lut: CompositeCurveLut,
        outPixels: IntArray,
    ) {
        require(outPixels.size >= LUT_SIZE) { "LUT pixel buffer must hold $LUT_SIZE entries" }
        for (i in 0 until LUT_SIZE) {
            val r8 = (lut.r[i].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val g8 = (lut.g[i].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val b8 = (lut.b[i].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            outPixels[i] = (0xFF shl 24) or (r8 shl 16) or (g8 shl 8) or b8
        }
    }
}
