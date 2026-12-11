package com.craftexpress.app.editing.export

/**
 * Thread-safe bounded buffer pool for strip export scratch arrays (`IntArray` and `FloatArray`)
 * targeting 4 GB RAM Android devices.
 *
 * Limits retained arrays per bucket and supports explicit [clear] in `finally` blocks so
 * multi-threaded exports reuse megabyte scratch allocations without leaking heap memory.
 */
class StripBufferPool(
    private val maxRetainedPerBucket: Int = DEFAULT_MAX_RETAINED_PER_BUCKET,
) {
    private val lock = Any()
    private val intBuckets = HashMap<Int, ArrayDeque<IntArray>>()
    private val floatBuckets = HashMap<Int, ArrayDeque<FloatArray>>()

    var allocationCount: Int = 0
        private set
    var reuseCount: Int = 0
        private set
    var inFlightCount: Int = 0
        private set

    val retainedCount: Int
        get() = synchronized(lock) {
            intBuckets.values.sumOf { it.size } + floatBuckets.values.sumOf { it.size }
        }

    fun borrowIntArray(exactSize: Int): IntArray {
        val safeSize = exactSize.coerceAtLeast(0)
        synchronized(lock) {
            inFlightCount += 1
            val bucket = intBuckets[safeSize]
            if (bucket != null && bucket.isNotEmpty()) {
                reuseCount += 1
                return bucket.removeLast()
            }
            allocationCount += 1
        }
        return IntArray(safeSize)
    }

    fun returnIntArray(buffer: IntArray?) {
        if (buffer == null) return
        synchronized(lock) {
            inFlightCount = (inFlightCount - 1).coerceAtLeast(0)
            if (buffer.isEmpty()) return
            val bucket = intBuckets.getOrPut(buffer.size) { ArrayDeque(maxRetainedPerBucket) }
            if (bucket.size < maxRetainedPerBucket) {
                bucket.addLast(buffer)
            }
        }
    }

    fun borrowFloatArray(exactSize: Int): FloatArray {
        val safeSize = exactSize.coerceAtLeast(0)
        synchronized(lock) {
            inFlightCount += 1
            val bucket = floatBuckets[safeSize]
            if (bucket != null && bucket.isNotEmpty()) {
                reuseCount += 1
                return bucket.removeLast()
            }
            allocationCount += 1
        }
        return FloatArray(safeSize)
    }

    fun returnFloatArray(buffer: FloatArray?) {
        if (buffer == null) return
        synchronized(lock) {
            inFlightCount = (inFlightCount - 1).coerceAtLeast(0)
            if (buffer.isEmpty()) return
            val bucket = floatBuckets.getOrPut(buffer.size) { ArrayDeque(maxRetainedPerBucket) }
            if (bucket.size < maxRetainedPerBucket) {
                bucket.addLast(buffer)
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            intBuckets.clear()
            floatBuckets.clear()
            inFlightCount = 0
        }
    }

    companion object {
        const val DEFAULT_MAX_RETAINED_PER_BUCKET = 6
    }
}
