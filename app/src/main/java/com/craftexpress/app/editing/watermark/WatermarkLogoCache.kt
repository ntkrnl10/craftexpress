package com.craftexpress.app.editing.watermark

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max

/**
 * Bounded LRU cache and local file importer for transparent PNG watermark logos.
 * Preview decodes are bounded to [PREVIEW_MAX_EDGE_PX] (512px) and trimmed on `onTrimMemory`.
 * Never calls [Bitmap.recycle] on preview-cached bitmaps so Compose/HWUI reads remain crash-free.
 */
object WatermarkLogoCache {

    const val PREVIEW_MAX_EDGE_PX = 512
    const val MAX_CACHED_LOGOS = 3

    private val lock = Any()
    private val previewCache = object : LinkedHashMap<String, Bitmap>(MAX_CACHED_LOGOS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
            size > MAX_CACHED_LOGOS
    }

    suspend fun importLogoFromUri(
        context: Context,
        uri: Uri,
        storageDir: File,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): File? = withContext(ioDispatcher) {
        runCatching {
            if (!storageDir.exists()) storageDir.mkdirs()
            val outFile = File(storageDir, "logo_${UUID.randomUUID()}.png")
            context.contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().buffered().use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext null
            outFile
        }.getOrNull()
    }

    suspend fun loadPreviewBitmap(
        logoPath: String?,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): Bitmap? {
        val cleanPath = logoPath?.takeIf { it.isNotBlank() } ?: return null
        synchronized(lock) {
            previewCache[cleanPath]?.takeIf { !it.isRecycled }?.let { return it }
        }
        return withContext(ioDispatcher) {
            val decoded = decodeBounded(cleanPath, PREVIEW_MAX_EDGE_PX) ?: return@withContext null
            synchronized(lock) {
                previewCache[cleanPath] = decoded
            }
            decoded
        }
    }

    fun loadExportBitmap(logoPath: String?, maxEdgePx: Int = 2048): Bitmap? {
        val cleanPath = logoPath?.takeIf { it.isNotBlank() } ?: return null
        return decodeBounded(cleanPath, maxEdgePx)
    }

    fun trim() {
        synchronized(lock) {
            previewCache.clear()
        }
    }

    private fun decodeBounded(filePath: String, maxEdgePx: Int): Bitmap? {
        val file = File(filePath)
        if (!file.exists() || !file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sample = 1
        var longest = max(rawW, rawH)
        while (longest / 2 >= maxEdgePx) {
            sample *= 2
            longest /= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(filePath, opts) ?: return null
        val curLong = max(decoded.width, decoded.height)
        if (curLong <= maxEdgePx) return decoded
        val scale = maxEdgePx.toFloat() / curLong.toFloat()
        val dstW = (decoded.width * scale).toInt().coerceAtLeast(1)
        val dstH = (decoded.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(decoded, dstW, dstH, true)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }
}
