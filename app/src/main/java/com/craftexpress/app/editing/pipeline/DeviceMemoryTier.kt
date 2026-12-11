package com.craftexpress.app.editing.pipeline

import android.app.ActivityManager
import android.content.Context
import androidx.compose.runtime.Immutable

enum class MemoryTier {
    LOW_RAM,
    STANDARD,
}

@Immutable
data class AdaptiveDeviceProfile(
    val tier: MemoryTier,
    val settledPreviewMaxEdgePx: Int,
    val interactiveDraftMaxEdgePx: Int,
    val coilMemoryCachePercent: Double,
    val coilDiskCacheMaxBytes: Long,
)

object DeviceMemoryTier {
    const val LOW_RAM_THRESHOLD_BYTES = 4_294_967_296L

    @Volatile
    private var cachedProfile: AdaptiveDeviceProfile? = null

    fun resolveMemoryTier(
        isLowRamDevice: Boolean,
        totalMemBytes: Long,
    ): MemoryTier = if (isLowRamDevice || (totalMemBytes in 1L..LOW_RAM_THRESHOLD_BYTES)) {
        MemoryTier.LOW_RAM
    } else {
        MemoryTier.STANDARD
    }

    fun profileFor(tier: MemoryTier): AdaptiveDeviceProfile = when (tier) {
        MemoryTier.LOW_RAM -> AdaptiveDeviceProfile(
            tier = MemoryTier.LOW_RAM,
            settledPreviewMaxEdgePx = 1280,
            interactiveDraftMaxEdgePx = 768,
            coilMemoryCachePercent = 0.12,
            coilDiskCacheMaxBytes = 48L * 1024L * 1024L,
        )
        MemoryTier.STANDARD -> AdaptiveDeviceProfile(
            tier = MemoryTier.STANDARD,
            settledPreviewMaxEdgePx = 1600,
            interactiveDraftMaxEdgePx = 960,
            coilMemoryCachePercent = 0.15,
            coilDiskCacheMaxBytes = 64L * 1024L * 1024L,
        )
    }

    fun detect(context: Context): AdaptiveDeviceProfile {
        cachedProfile?.let { return it }
        val resolvedTier = runCatching {
            val activityManager = context.applicationContext
                .getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (activityManager == null) {
                MemoryTier.STANDARD
            } else {
                val memInfo = ActivityManager.MemoryInfo()
                activityManager.getMemoryInfo(memInfo)
                resolveMemoryTier(
                    isLowRamDevice = activityManager.isLowRamDevice,
                    totalMemBytes = memInfo.totalMem,
                )
            }
        }.getOrDefault(MemoryTier.STANDARD)
        return profileFor(resolvedTier).also { cachedProfile = it }
    }
}
