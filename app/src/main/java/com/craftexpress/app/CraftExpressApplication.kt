package com.craftexpress.app

import android.app.Application
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.request.allowHardware
import coil3.request.bitmapConfig
import coil3.request.crossfade
import com.craftexpress.app.di.AppContainer
import com.craftexpress.app.editing.pipeline.DeviceMemoryTier
import java.io.File

class CraftExpressApplication : Application(), SingletonImageLoader.Factory {

    val appContainer: AppContainer by lazy { AppContainer(this) }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val profile = DeviceMemoryTier.detect(this)
        return ImageLoader.Builder(context)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, profile.coilMemoryCachePercent)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, IMAGE_DISK_CACHE_DIR))
                    .maxSizeBytes(profile.coilDiskCacheMaxBytes)
                    .build()
            }
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowHardware(true)
            .crossfade(false)
            .build()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        appContainer.onTrimMemory(level)
        val shouldTrimCache = level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        if (shouldTrimCache) {
            runCatching {
                SingletonImageLoader.get(this).memoryCache?.clear()
            }
        }
    }

    companion object {
        const val MAX_IMAGE_CACHE_HEAP_PERCENT = 0.15
        const val LOW_RAM_IMAGE_CACHE_HEAP_PERCENT = 0.12
        private const val IMAGE_DISK_CACHE_DIR = "image_cache"
    }
}
