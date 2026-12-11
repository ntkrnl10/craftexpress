package com.craftexpress.app.editing.pipeline

import com.craftexpress.app.data.LocalPhotoLibraryRepository
import com.craftexpress.app.editing.color.DynamicRangeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class CorePerformanceOptimizationsTest {

    @Test
    fun deviceMemoryTierClassifiesLowRamAndStandardDevicesAccurately() {
        assertEquals(
            MemoryTier.LOW_RAM,
            DeviceMemoryTier.resolveMemoryTier(isLowRamDevice = true, totalMemBytes = 8L * 1024L * 1024L * 1024L),
        )
        assertEquals(
            MemoryTier.LOW_RAM,
            DeviceMemoryTier.resolveMemoryTier(isLowRamDevice = false, totalMemBytes = 3_000_000_000L),
        )
        assertEquals(
            MemoryTier.LOW_RAM,
            DeviceMemoryTier.resolveMemoryTier(isLowRamDevice = false, totalMemBytes = DeviceMemoryTier.LOW_RAM_THRESHOLD_BYTES),
        )
        assertEquals(
            MemoryTier.STANDARD,
            DeviceMemoryTier.resolveMemoryTier(isLowRamDevice = false, totalMemBytes = DeviceMemoryTier.LOW_RAM_THRESHOLD_BYTES + 1L),
        )
        assertEquals(
            MemoryTier.STANDARD,
            DeviceMemoryTier.resolveMemoryTier(isLowRamDevice = false, totalMemBytes = 0L),
        )

        val lowRamProfile = DeviceMemoryTier.profileFor(MemoryTier.LOW_RAM)
        assertEquals(1280, lowRamProfile.settledPreviewMaxEdgePx)
        assertEquals(768, lowRamProfile.interactiveDraftMaxEdgePx)
        assertEquals(0.12, lowRamProfile.coilMemoryCachePercent, 1e-6)

        val standardProfile = DeviceMemoryTier.profileFor(MemoryTier.STANDARD)
        assertEquals(1600, standardProfile.settledPreviewMaxEdgePx)
        assertEquals(960, standardProfile.interactiveDraftMaxEdgePx)
        assertEquals(0.15, standardProfile.coilMemoryCachePercent, 1e-6)
    }

    @Test
    fun workerCountClampsBetweenTwoAndSixAcrossCoreCounts() {
        assertEquals(2, CpuPixelEditProcessor.computeWorkerCount(1))
        assertEquals(2, CpuPixelEditProcessor.computeWorkerCount(2))
        assertEquals(4, CpuPixelEditProcessor.computeWorkerCount(4))
        assertEquals(6, CpuPixelEditProcessor.computeWorkerCount(8))
        assertEquals(6, CpuPixelEditProcessor.computeWorkerCount(16))
    }

    @Test
    fun previewBufferPoolReusesByteArraysAndClearsOnTrim() {
        val pool = PreviewBufferPool()
        val first = pool.borrowByteArray(4096)
        assertEquals(1, pool.byteAllocations)
        assertEquals(0, pool.byteReuses)

        pool.returnByteArray(first)
        assertEquals(1, pool.retainedArrayCount)

        val reused = pool.borrowByteArray(4096)
        assertSame(first, reused)
        assertEquals(1, pool.byteAllocations)
        assertEquals(1, pool.byteReuses)
        assertEquals(0, pool.retainedArrayCount)

        pool.returnByteArray(reused)
        pool.trim()
        assertEquals(0, pool.retainedArrayCount)
    }

    @Test
    fun mediaStoreIdExtractionAndCacheKeyMatchExpectedUris() {
        assertEquals(
            12345L,
            LocalPhotoLibraryRepository.extractMediaStoreId("content://media/external/images/media/12345"),
        )
        assertEquals(
            987L,
            LocalPhotoLibraryRepository.extractMediaStoreId("content://media/external_primary/images/media/987?param=1"),
        )
        assertNull(LocalPhotoLibraryRepository.extractMediaStoreId("content://com.android.providers.media.documents/document/image%3A12"))
        assertNull(LocalPhotoLibraryRepository.extractMediaStoreId("file:///sdcard/DCIM/test.jpg"))

        val key1 = LocalPhotoLibraryRepository.MetadataCacheKey(101L, 1_700_000_000L, 4096L)
        val key2 = LocalPhotoLibraryRepository.MetadataCacheKey(101L, 1_700_000_000L, 4096L)
        val cached = LocalPhotoLibraryRepository.CachedPhotoMetadata(
            key = key1,
            width = 4000,
            height = 3000,
            isRawDng = false,
            dynamicRange = DynamicRangeType.ULTRA_HDR_GAINMAP,
            dateTakenEpochMs = 1_699_000_000L,
        )
        assertEquals(key1, key2)
        assertEquals(DynamicRangeType.ULTRA_HDR_GAINMAP, cached.dynamicRange)
    }
}
