package com.craftexpress.app.editing.vision

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.pipeline.AdjustmentMath
import com.craftexpress.app.editing.pipeline.ImageLoadResult
import com.craftexpress.app.editing.pipeline.SourceImageDecoder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 100% offline perceptual OkLab color-statistics extractor for Harmonix™ VISION Reference Color Match.
 * Decodes only a bounded thumbnail (`<= 256 px` long edge) and recycles it immediately.
 */
object ReferenceColorMatchAnalyzer {

    const val MAX_REFERENCE_EDGE_PX = 256
    private const val INV_255 = 1f / 255f

    fun linearRgbToOklab(r: Float, g: Float, b: Float, outLab: FloatArray) {
        val lr = max(0f, r)
        val lg = max(0f, g)
        val lb = max(0f, b)

        val l = 0.4122214708f * lr + 0.5363325363f * lg + 0.0514459929f * lb
        val m = 0.2119034982f * lr + 0.6806995451f * lg + 0.1073969566f * lb
        val s = 0.0883024619f * lr + 0.2817188376f * lg + 0.6299787005f * lb

        val lCbrt = cbrt(l.toDouble()).toFloat()
        val mCbrt = cbrt(m.toDouble()).toFloat()
        val sCbrt = cbrt(s.toDouble()).toFloat()

        outLab[0] = 0.2104542553f * lCbrt + 0.7936177850f * mCbrt - 0.0040720468f * sCbrt
        outLab[1] = 1.9779984951f * lCbrt - 2.4285922050f * mCbrt + 0.4505937099f * sCbrt
        outLab[2] = 0.0259040371f * lCbrt + 0.7827717662f * mCbrt - 0.8086757660f * sCbrt
    }

    fun oklabToLinearRgb(lVal: Float, aVal: Float, bVal: Float, outRgb: FloatArray) {
        val lCbrt = lVal + 0.3963377774f * aVal + 0.2158037573f * bVal
        val mCbrt = lVal - 0.1055613458f * aVal - 0.0638541728f * bVal
        val sCbrt = lVal - 0.0894841775f * aVal - 1.2914855480f * bVal

        val l = lCbrt * lCbrt * lCbrt
        val m = mCbrt * mCbrt * mCbrt
        val s = sCbrt * sCbrt * sCbrt

        outRgb[0] = (+4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s).coerceAtLeast(0f)
        outRgb[1] = (-1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s).coerceAtLeast(0f)
        outRgb[2] = (-0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s).coerceAtLeast(0f)
    }

    /**
     * Streaming OkLab statistics accumulator so both full-buffer CPU rendering and bounded
     * strip-based export compute bit-identical source statistics without allocating a full-res copy.
     */
    class StatsAccumulator {
        private var sumL = 0.0
        private var sumL2 = 0.0
        private var sumA = 0.0
        private var sumA2 = 0.0
        private var sumB = 0.0
        private var sumB2 = 0.0
        private var count = 0L
        private val lab = FloatArray(3)

        fun addLinearRgb(r: Float, g: Float, b: Float) {
            linearRgbToOklab(r, g, b, lab)
            val l = lab[0].toDouble()
            val a = lab[1].toDouble()
            val bv = lab[2].toDouble()
            sumL += l
            sumL2 += l * l
            sumA += a
            sumA2 += a * a
            sumB += bv
            sumB2 += bv * bv
            count++
        }

        fun addSrgb(r: Float, g: Float, b: Float) {
            addLinearRgb(
                AdjustmentMath.srgbToLinear(r.coerceIn(0f, 1f)),
                AdjustmentMath.srgbToLinear(g.coerceIn(0f, 1f)),
                AdjustmentMath.srgbToLinear(b.coerceIn(0f, 1f)),
            )
        }

        fun addArgbPixels(pixels: IntArray, offset: Int = 0, count: Int = pixels.size - offset) {
            val end = (offset + count).coerceAtMost(pixels.size)
            for (i in offset until end) {
                val argb = pixels[i]
                if ((argb ushr 24) == 0) continue
                val r = ((argb ushr 16) and 0xFF) * INV_255
                val g = ((argb ushr 8) and 0xFF) * INV_255
                val b = (argb and 0xFF) * INV_255
                addSrgb(r, g, b)
            }
        }

        fun build(label: String = ""): ReferenceColorStats {
            if (count <= 0L) {
                return ReferenceColorStats(
                    meanL = 0.5f,
                    stdL = 0.15f,
                    meanA = 0f,
                    stdA = 0.05f,
                    meanB = 0f,
                    stdB = 0.05f,
                    label = label,
                ).validated()
            }
            val n = count.toDouble()
            val meanL = sumL / n
            val meanA = sumA / n
            val meanB = sumB / n

            val varL = max(1e-6, (sumL2 / n) - meanL * meanL)
            val varA = max(1e-6, (sumA2 / n) - meanA * meanA)
            val varB = max(1e-6, (sumB2 / n) - meanB * meanB)

            return ReferenceColorStats(
                meanL = meanL.toFloat(),
                stdL = sqrt(varL).toFloat(),
                meanA = meanA.toFloat(),
                stdA = sqrt(varA).toFloat(),
                meanB = meanB.toFloat(),
                stdB = sqrt(varB).toFloat(),
                label = label,
            ).validated()
        }
    }

    fun extractStatsFromArgbPixels(
        pixels: IntArray,
        count: Int = pixels.size,
        label: String = "",
    ): ReferenceColorStats {
        val acc = StatsAccumulator()
        acc.addArgbPixels(pixels, offset = 0, count = count)
        return acc.build(label)
    }

    suspend fun extractStatsFromUri(
        context: Context,
        uri: Uri,
        label: String = "",
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): ReferenceColorStats? {
        val decoder = SourceImageDecoder(context, ioDispatcher)
        val loaded = decoder.decodeWorkingImage(uri.toString(), MAX_REFERENCE_EDGE_PX)
        val working = (loaded as? ImageLoadResult.Success)?.image ?: return null
        val bitmap = working.bitmap
        val resolvedLabel = if (label.isNotBlank()) {
            label
        } else {
            withContext(ioDispatcher) { queryDisplayName(context, uri) }
        }
        return try {
            val total = bitmap.width * bitmap.height
            if (total <= 0) return null
            val pixels = IntArray(total)
            AndroidColorSpaceBridge.readNativeArgbPixels(bitmap, pixels)
            extractStatsFromArgbPixels(pixels, total, resolvedLabel)
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()
        val raw = queried?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: DEFAULT_REFERENCE_LABEL
        return ReferenceColorStats.sanitizeLabel(raw).ifEmpty { DEFAULT_REFERENCE_LABEL }
    }

    private const val DEFAULT_REFERENCE_LABEL = "Reference"
}
