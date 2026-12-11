package com.craftexpress.app.editing.pipeline

import android.graphics.Bitmap
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.WorkingColorSpace

/**
 * Thread-safe bounded buffer pool for interactive 60 FPS editor previews.
 *
 * Reuses `IntArray` / `FloatArray` working buffers and double-buffered swap-before-write
 * `Bitmap` pairs matching active preview dimensions so slider scrubbing generates near-zero GC churn.
 * Never calls [Bitmap.recycle]; dropped buffers are left for safe ART GC reclamation.
 */
class PreviewBufferPool(
    private val maxRetainedPerBucket: Int = DEFAULT_MAX_RETAINED_PER_BUCKET,
    private val maxBitmapPairs: Int = DEFAULT_MAX_BITMAP_PAIRS,
) {
    class DoubleBufferedBitmapPair internal constructor(
        val width: Int,
        val height: Int,
        val workingColorSpace: WorkingColorSpace,
        private val slotA: Bitmap,
        private val slotB: Bitmap,
    ) {
        private var useSlotA = true

        /**
         * Swap-before-write: returns the back-buffer slot not currently bound to the latest frame.
         */
        fun nextWriteTarget(): Bitmap {
            val target = if (useSlotA) slotA else slotB
            useSlotA = !useSlotA
            return target
        }
    }

    private data class BitmapPairKey(
        val width: Int,
        val height: Int,
        val workingColorSpace: WorkingColorSpace,
    )

    private val lock = Any()
    private val intBuckets = HashMap<Int, ArrayDeque<IntArray>>()
    private val floatBuckets = HashMap<Int, ArrayDeque<FloatArray>>()
    private val byteBuckets = HashMap<Int, ArrayDeque<ByteArray>>()
    private val bitmapPairBuckets = HashMap<BitmapPairKey, ArrayDeque<DoubleBufferedBitmapPair>>()

    var intAllocations: Int = 0
        private set
    var intReuses: Int = 0
        private set
    var floatAllocations: Int = 0
        private set
    var floatReuses: Int = 0
        private set
    var byteAllocations: Int = 0
        private set
    var byteReuses: Int = 0
        private set
    var bitmapPairAllocations: Int = 0
        private set
    var bitmapPairReuses: Int = 0
        private set

    val retainedArrayCount: Int
        get() = synchronized(lock) {
            intBuckets.values.sumOf { it.size } +
                floatBuckets.values.sumOf { it.size } +
                byteBuckets.values.sumOf { it.size }
        }

    fun borrowIntArray(exactSize: Int): IntArray {
        val safeSize = exactSize.coerceAtLeast(0)
        synchronized(lock) {
            val bucket = intBuckets[safeSize]
            if (bucket != null && bucket.isNotEmpty()) {
                intReuses += 1
                return bucket.removeLast()
            }
            intAllocations += 1
        }
        return IntArray(safeSize)
    }

    fun returnIntArray(buffer: IntArray?) {
        if (buffer == null || buffer.isEmpty()) return
        synchronized(lock) {
            val bucket = intBuckets.getOrPut(buffer.size) { ArrayDeque(maxRetainedPerBucket) }
            if (bucket.size < maxRetainedPerBucket) {
                bucket.addLast(buffer)
            }
        }
    }

    fun borrowFloatArray(exactSize: Int): FloatArray {
        val safeSize = exactSize.coerceAtLeast(0)
        synchronized(lock) {
            val bucket = floatBuckets[safeSize]
            if (bucket != null && bucket.isNotEmpty()) {
                floatReuses += 1
                return bucket.removeLast()
            }
            floatAllocations += 1
        }
        return FloatArray(safeSize)
    }

    fun returnFloatArray(buffer: FloatArray?) {
        if (buffer == null || buffer.isEmpty()) return
        synchronized(lock) {
            val bucket = floatBuckets.getOrPut(buffer.size) { ArrayDeque(maxRetainedPerBucket) }
            if (bucket.size < maxRetainedPerBucket) {
                bucket.addLast(buffer)
            }
        }
    }

    fun borrowByteArray(exactSize: Int): ByteArray {
        val safeSize = exactSize.coerceAtLeast(0)
        synchronized(lock) {
            val bucket = byteBuckets[safeSize]
            if (bucket != null && bucket.isNotEmpty()) {
                byteReuses += 1
                return bucket.removeLast()
            }
            byteAllocations += 1
        }
        return ByteArray(safeSize)
    }

    fun returnByteArray(buffer: ByteArray?) {
        if (buffer == null || buffer.isEmpty()) return
        synchronized(lock) {
            val bucket = byteBuckets.getOrPut(buffer.size) { ArrayDeque(maxRetainedPerBucket) }
            if (bucket.size < maxRetainedPerBucket) {
                bucket.addLast(buffer)
            }
        }
    }

    fun acquireBitmapPair(
        width: Int,
        height: Int,
        workingColorSpace: WorkingColorSpace,
    ): DoubleBufferedBitmapPair {
        val key = BitmapPairKey(width, height, workingColorSpace)
        synchronized(lock) {
            val bucket = bitmapPairBuckets[key]
            if (bucket != null && bucket.isNotEmpty()) {
                bitmapPairReuses += 1
                return bucket.removeLast()
            }
            bitmapPairAllocations += 1
        }
        val slotA = AndroidColorSpaceBridge.createTaggedBitmap(width, height, workingColorSpace)
        val slotB = AndroidColorSpaceBridge.createTaggedBitmap(width, height, workingColorSpace)
        return DoubleBufferedBitmapPair(
            width = width,
            height = height,
            workingColorSpace = workingColorSpace,
            slotA = slotA,
            slotB = slotB,
        )
    }

    fun releaseBitmapPair(pair: DoubleBufferedBitmapPair?) {
        if (pair == null) return
        val key = BitmapPairKey(pair.width, pair.height, pair.workingColorSpace)
        synchronized(lock) {
            val totalPairs = bitmapPairBuckets.values.sumOf { it.size }
            if (totalPairs >= maxBitmapPairs) return
            val bucket = bitmapPairBuckets.getOrPut(key) { ArrayDeque(maxBitmapPairs) }
            if (bucket.size < maxBitmapPairs) {
                bucket.addLast(pair)
            }
        }
    }

    fun trim() {
        synchronized(lock) {
            intBuckets.clear()
            floatBuckets.clear()
            byteBuckets.clear()
            bitmapPairBuckets.clear()
        }
    }

    companion object {
        const val DEFAULT_MAX_RETAINED_PER_BUCKET = 6
        const val DEFAULT_MAX_BITMAP_PAIRS = 2
    }
}
