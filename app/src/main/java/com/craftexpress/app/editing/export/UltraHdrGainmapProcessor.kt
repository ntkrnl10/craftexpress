package com.craftexpress.app.editing.export

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Gainmap
import android.os.Build
import androidx.annotation.RequiresApi
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.geometry.GeometryBitmapTransformer
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Memory-safe Ultra HDR Gainmap utility for Android 14+ (API 34+).
 * Preserves/transforms an existing [Gainmap] through crop/rotation geometry or constructs
 * a half-resolution log-domain luminance Gainmap from the edited SDR base + tone parameters.
 */
object UltraHdrGainmapProcessor {

    private const val GAINMAP_SCALE_FACTOR = 2
    private const val DEFAULT_DISPLAY_RATIO_MAX = 3.2f

    fun isSupported(apiLevel: Int = Build.VERSION.SDK_INT): Boolean =
        apiLevel >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    /**
     * Clones [rawGainmap] cleanly before the decoded base bitmap is recycled.
     */
    fun cloneGainmap(rawGainmap: Any?): Any? {
        if (rawGainmap == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return null
        }
        return cloneGainmapApi34(rawGainmap as Gainmap)
    }

    fun recycleGainmap(rawGainmap: Any?) {
        if (rawGainmap == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return
        }
        runCatching {
            val contents = (rawGainmap as? Gainmap)?.gainmapContents
            if (contents != null && !contents.isRecycled) {
                contents.recycle()
            }
        }
    }

    /**
     * Applies or reconstructs a valid [Gainmap] onto [exportedSdrBitmap] (mutating its gainmap slot
     * only on API 34+ when valid). Does nothing and returns false on unsupported OS levels.
     */
    fun attachGainmapToExportBitmap(
        exportedSdrBitmap: Bitmap,
        sourceGainmap: Any?,
        sourceWidth: Int,
        sourceHeight: Int,
        geometry: GeometryAdjustments,
        hdrIntensity: Float = 1f,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return false
        }
        return attachGainmapApi34(
            exportedSdrBitmap = exportedSdrBitmap,
            sourceGainmap = sourceGainmap as? Gainmap,
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            geometry = geometry,
            hdrIntensity = hdrIntensity.coerceIn(0.25f, 1.5f),
        )
    }

    /**
     * Pure JVM helper computing a normalized half-res gainmap weight in `[0..255]` from
     * linear sRGB/P3 luminance (`0..1`). Used both by Android gainmap synthesis and unit tests.
     */
    fun computeSyntheticGainByte(
        r: Int,
        g: Int,
        b: Int,
        highlightLift: Float = 1f,
    ): Int {
        val rf = (r and 0xFF) / 255f
        val gf = (g and 0xFF) / 255f
        val bf = (b and 0xFF) / 255f
        // Fast perceptual luminance approx in sRGB-ish gamma domain, then smooth knee above 0.45
        val luma = (0.2126f * rf + 0.7152f * gf + 0.0722f * bf).coerceIn(0f, 1f)
        val knee = ((luma - 0.42f) / 0.58f).coerceIn(0f, 1f)
        val curved = knee.pow(1.35f) * highlightLift.coerceIn(0.25f, 1.5f)
        return (curved.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun cloneGainmapApi34(source: Gainmap): Gainmap? {
        val srcContents = source.gainmapContents
        val copiedContents = srcContents.copy(
            srcContents.config ?: Bitmap.Config.ALPHA_8,
            false,
        ) ?: return null
        return Gainmap(source, copiedContents)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun attachGainmapApi34(
        exportedSdrBitmap: Bitmap,
        sourceGainmap: Gainmap?,
        sourceWidth: Int,
        sourceHeight: Int,
        geometry: GeometryAdjustments,
        hdrIntensity: Float,
    ): Boolean {
        val outW = exportedSdrBitmap.width
        val outH = exportedSdrBitmap.height
        if (outW <= 0 || outH <= 0) return false

        val gainW = max(1, outW / GAINMAP_SCALE_FACTOR)
        val gainH = max(1, outH / GAINMAP_SCALE_FACTOR)
        val usableSourceGainmap = sourceGainmap?.takeUnless { it.gainmapContents.isRecycled }

        val gainmap = if (usableSourceGainmap != null) {
            transformExistingGainmap(
                sourceGainmap = usableSourceGainmap,
                geometry = geometry,
                targetGainW = gainW,
                targetGainH = gainH,
            )
        } else {
            buildSyntheticGainmap(
                sdrBitmap = exportedSdrBitmap,
                gainW = gainW,
                gainH = gainH,
                hdrIntensity = hdrIntensity,
            )
        }

        exportedSdrBitmap.gainmap = gainmap
        return true
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun transformExistingGainmap(
        sourceGainmap: Gainmap,
        geometry: GeometryAdjustments,
        targetGainW: Int,
        targetGainH: Int,
    ): Gainmap {
        val origBitmap = sourceGainmap.gainmapContents
        val transformedContents = if (geometry.isIdentity) {
            if (origBitmap.width == targetGainW && origBitmap.height == targetGainH) {
                origBitmap.copy(origBitmap.config ?: Bitmap.Config.ARGB_8888, false) ?: origBitmap
            } else {
                Bitmap.createScaledBitmap(origBitmap, targetGainW, targetGainH, true)
            }
        } else {
            val argbSrc = when (origBitmap.config) {
                Bitmap.Config.ARGB_8888 -> origBitmap
                Bitmap.Config.ALPHA_8 -> convertAlpha8ToGrayscaleArgb(origBitmap)
                else -> origBitmap.copy(Bitmap.Config.ARGB_8888, false) ?: origBitmap
            }
            val warped = GeometryBitmapTransformer.transformBitmap(
                source = argbSrc,
                fullSourceWidth = argbSrc.width.coerceAtLeast(1),
                fullSourceHeight = argbSrc.height.coerceAtLeast(1),
                geometry = geometry,
                outputWidth = targetGainW,
                outputHeight = targetGainH,
                workingColorSpace = com.craftexpress.app.editing.color.WorkingColorSpace.SRGB,
            )
            if (argbSrc !== origBitmap && argbSrc !== warped && !argbSrc.isRecycled) {
                argbSrc.recycle()
            }
            if (origBitmap.config == Bitmap.Config.ALPHA_8) {
                val alphaOnly = convertLumaToAlpha8(warped)
                if (warped !== origBitmap && !warped.isRecycled) warped.recycle()
                alphaOnly
            } else {
                warped
            }
        }
        return Gainmap(sourceGainmap, transformedContents)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun buildSyntheticGainmap(
        sdrBitmap: Bitmap,
        gainW: Int,
        gainH: Int,
        hdrIntensity: Float,
    ): Gainmap {
        val gainBitmap = Bitmap.createBitmap(gainW, gainH, Bitmap.Config.ALPHA_8)
        val sdrW = sdrBitmap.width
        val sdrH = sdrBitmap.height
        val rowPixels = IntArray(sdrW)
        val alphaRow = ByteArray(gainW)
        val gainBytes = ByteArray(gainW * gainH)

        for (gy in 0 until gainH) {
            val sy = ((gy + 0.5f) * sdrH / gainH).toInt().coerceIn(0, sdrH - 1)
            sdrBitmap.getPixels(rowPixels, 0, sdrW, 0, sy, sdrW, 1)
            for (gx in 0 until gainW) {
                val sx = ((gx + 0.5f) * sdrW / gainW).toInt().coerceIn(0, sdrW - 1)
                val argb = rowPixels[sx]
                val gainByte = computeSyntheticGainByte(
                    r = (argb ushr 16) and 0xFF,
                    g = (argb ushr 8) and 0xFF,
                    b = argb and 0xFF,
                    highlightLift = hdrIntensity,
                )
                alphaRow[gx] = gainByte.toByte()
            }
            System.arraycopy(alphaRow, 0, gainBytes, gy * gainW, gainW)
        }
        gainBitmap.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(gainBytes))

        val maxRatio = DEFAULT_DISPLAY_RATIO_MAX * sqrt(hdrIntensity.coerceIn(0.5f, 1.4f))
        return Gainmap(gainBitmap).apply {
            setRatioMin(1f, 1f, 1f)
            setRatioMax(maxRatio, maxRatio, maxRatio)
            setGamma(1.2f, 1.2f, 1.2f)
            setEpsilonSdr(1f / 64f, 1f / 64f, 1f / 64f)
            setEpsilonHdr(1f / 64f, 1f / 64f, 1f / 64f)
            minDisplayRatioForHdrTransition = 1f
            displayRatioForFullHdr = maxRatio
        }
    }

    private fun convertLumaToAlpha8(argbBitmap: Bitmap): Bitmap {
        val w = argbBitmap.width
        val h = argbBitmap.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val row = IntArray(w)
        val bytes = ByteArray(w * h)
        for (y in 0 until h) {
            argbBitmap.getPixels(row, 0, w, 0, y, w, 1)
            val base = y * w
            for (x in 0 until w) {
                val c = row[x]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val luma = ((r * 54 + g * 183 + b * 19) shr 8).coerceIn(0, 255)
                bytes[base + x] = luma.toByte()
            }
        }
        out.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(bytes))
        return out
    }

    private fun convertAlpha8ToGrayscaleArgb(alphaBitmap: Bitmap): Bitmap {
        val w = alphaBitmap.width.coerceAtLeast(1)
        val h = alphaBitmap.height.coerceAtLeast(1)
        val alphaBytes = ByteArray(w * h)
        alphaBitmap.copyPixelsToBuffer(java.nio.ByteBuffer.wrap(alphaBytes))
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val row = IntArray(w)
        for (y in 0 until h) {
            val base = y * w
            for (x in 0 until w) {
                val a = alphaBytes[base + x].toInt() and 0xFF
                row[x] = (0xFF shl 24) or (a shl 16) or (a shl 8) or a
            }
            out.setPixels(row, 0, w, 0, y, w, 1)
        }
        return out
    }
}
