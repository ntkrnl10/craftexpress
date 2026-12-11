package com.craftexpress.app.editing.presets

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.pipeline.CpuPixelEditProcessor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Generates and caches tiny sRGB live preset preview thumbnails on background threads
 * within a strict memory budget (< 2 MB total for all cached thumbnails combined).
 */
class PresetThumbnailGenerator(
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private data class ThumbnailKey(
        val photoKey: String,
        val presetId: String,
        val updatedAtEpochMs: Long,
    )

    private data class BaseSample(
        val photoKey: String,
        val width: Int,
        val height: Int,
        val srgbPixels: IntArray,
    )

    private val lock = Any()
    private var baseSample: BaseSample? = null
    private val lruCache = object : LinkedHashMap<ThumbnailKey, Bitmap>(
        MAX_CACHE_ENTRIES + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ThumbnailKey, Bitmap>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    suspend fun renderThumbnail(
        photoKey: String,
        sourceBitmap: Bitmap,
        preset: PhotoPreset,
    ): Bitmap? = withContext(computeDispatcher) {
        if (sourceBitmap.isRecycled || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) {
            return@withContext null
        }

        val key = ThumbnailKey(
            photoKey = photoKey,
            presetId = preset.id,
            updatedAtEpochMs = preset.updatedAtEpochMs,
        )
        synchronized(lock) {
            lruCache[key]?.takeIf { !it.isRecycled }?.let { return@withContext it }
        }

        ensureActive()
        val sample = getOrCreateBaseSample(photoKey, sourceBitmap) ?: return@withContext null
        ensureActive()

        val outPixels = IntArray(sample.srgbPixels.size)
        CpuPixelEditProcessor.processArgbBuffer(
            source = sample.srgbPixels,
            destination = outPixels,
            width = sample.width,
            height = sample.height,
            adjustments = preset.adjustments,
            workingColorSpace = WorkingColorSpace.SRGB,
        )
        ensureActive()

        val thumb = createBitmap(
            sample.width,
            sample.height,
            Bitmap.Config.ARGB_8888,
            true,
            ColorSpace.get(ColorSpace.Named.SRGB),
        )
        thumb.setPixels(outPixels, 0, sample.width, 0, 0, sample.width, sample.height)

        synchronized(lock) {
            lruCache[key] = thumb
        }
        thumb
    }

    fun getCachedThumbnails(
        photoKey: String,
        presets: List<PhotoPreset>,
    ): Map<String, Bitmap> = synchronized(lock) {
        val result = LinkedHashMap<String, Bitmap>(presets.size)
        for (preset in presets) {
            val key = ThumbnailKey(photoKey, preset.id, preset.updatedAtEpochMs)
            val bmp = lruCache[key]
            if (bmp != null && !bmp.isRecycled) {
                result[preset.id] = bmp
            }
        }
        result
    }

    fun clear() {
        synchronized(lock) {
            lruCache.clear()
            baseSample = null
        }
    }

    private fun getOrCreateBaseSample(
        photoKey: String,
        sourceBitmap: Bitmap,
    ): BaseSample? {
        synchronized(lock) {
            val current = baseSample
            if (current != null && current.photoKey == photoKey) {
                return current
            }
        }

        if (sourceBitmap.isRecycled || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) {
            return null
        }

        val srcW = sourceBitmap.width
        val srcH = sourceBitmap.height
        val longEdge = max(srcW, srcH)
        val scale = if (longEdge > MAX_THUMBNAIL_EDGE_PX) {
            MAX_THUMBNAIL_EDGE_PX.toFloat() / longEdge.toFloat()
        } else {
            1f
        }
        val targetW = (srcW * scale).roundToInt().coerceIn(1, MAX_THUMBNAIL_EDGE_PX)
        val targetH = (srcH * scale).roundToInt().coerceIn(1, MAX_THUMBNAIL_EDGE_PX)

        val tinySrgb = createBitmap(
            targetW,
            targetH,
            Bitmap.Config.ARGB_8888,
            true,
            ColorSpace.get(ColorSpace.Named.SRGB),
        )
        val canvas = Canvas(tinySrgb)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(
            sourceBitmap,
            Rect(0, 0, srcW, srcH),
            Rect(0, 0, targetW, targetH),
            paint,
        )

        val pixels = IntArray(targetW * targetH)
        tinySrgb.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
        tinySrgb.recycle()

        val created = BaseSample(
            photoKey = photoKey,
            width = targetW,
            height = targetH,
            srgbPixels = pixels,
        )
        synchronized(lock) {
            baseSample = created
        }
        return created
    }

    companion object {
        const val MAX_THUMBNAIL_EDGE_PX = 144
        const val MAX_CACHE_ENTRIES = 32
    }
}
