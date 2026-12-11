package com.craftexpress.app.editing.masking

import com.craftexpress.app.editing.retouch.NormalizedPoint
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Morphological and brush-composition cleanup processor for compact [SoftMaskBuffer] mattes.
 *
 * Prunes tiny disconnected foreground islands, fills interior pinholes, and composites additive /
 * subtractive feathered brush strokes in resolution-independent source-normalized coordinates.
 */
object MaskCleanupProcessor {

    private const val MIN_ISLAND_AREA_RATIO: Float = 0.015f
    private const val MAX_HOLE_FILL_RATIO: Float = 0.025f

    fun createEmptyMask(width: Int, height: Int): SoftMaskBuffer =
        SoftMaskBuffer.createEmpty(width, height)

    /**
     * Cleans up noisy connected components from raw neural/color segmentation mattes while
     * preserving continuous soft transition borders.
     */
    fun cleanupAiMask(mask: SoftMaskBuffer): SoftMaskBuffer {
        val w = mask.width
        val h = mask.height
        val total = w * h
        if (w <= 4 || h <= 4) return mask

        val src = mask.alpha
        val out = src.copyOf()

        // Binary classification at 0.5 threshold for topological island/hole detection.
        val binary = BooleanArray(total) { i -> (src[i].toInt() and 0xFF) >= 128 }
        val visited = BooleanArray(total)
        val queue = IntArray(total)

        data class Component(val pixels: IntArray, val size: Int)
        val components = ArrayList<Component>()
        var largestSize = 0

        for (i in 0 until total) {
            if (!binary[i] || visited[i]) continue
            var head = 0
            var tail = 0
            queue[tail++] = i
            visited[i] = true
            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % w
                val cy = cur / w
                if (cx > 0) {
                    val left = cur - 1
                    if (binary[left] && !visited[left]) {
                        visited[left] = true
                        queue[tail++] = left
                    }
                }
                if (cx + 1 < w) {
                    val right = cur + 1
                    if (binary[right] && !visited[right]) {
                        visited[right] = true
                        queue[tail++] = right
                    }
                }
                if (cy > 0) {
                    val up = cur - w
                    if (binary[up] && !visited[up]) {
                        visited[up] = true
                        queue[tail++] = up
                    }
                }
                if (cy + 1 < h) {
                    val down = cur + w
                    if (binary[down] && !visited[down]) {
                        visited[down] = true
                        queue[tail++] = down
                    }
                }
            }
            val arr = queue.copyOf(tail)
            components.add(Component(arr, tail))
            if (tail > largestSize) largestSize = tail
        }

        // Remove tiny stray foreground specks unless they belong to the largest component.
        val minKeepCount = max(12, (total * MIN_ISLAND_AREA_RATIO).roundToInt())
        for (comp in components) {
            if (comp.size < minKeepCount && comp.size < largestSize) {
                for (p in comp.pixels) {
                    out[p] = 0
                    binary[p] = false
                }
            }
        }

        // Fill enclosed background pinholes that do not touch the image border and are smaller
        // than MAX_HOLE_FILL_RATIO of the frame.
        visited.fill(false)
        val maxHoleCount = (total * MAX_HOLE_FILL_RATIO).roundToInt().coerceAtLeast(8)
        for (i in 0 until total) {
            if (binary[i] || visited[i]) continue
            var head = 0
            var tail = 0
            var touchesBorder = false
            queue[tail++] = i
            visited[i] = true
            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % w
                val cy = cur / w
                if (cx == 0 || cy == 0 || cx == w - 1 || cy == h - 1) {
                    touchesBorder = true
                }
                if (cx > 0) {
                    val left = cur - 1
                    if (!binary[left] && !visited[left]) {
                        visited[left] = true
                        queue[tail++] = left
                    }
                }
                if (cx + 1 < w) {
                    val right = cur + 1
                    if (!binary[right] && !visited[right]) {
                        visited[right] = true
                        queue[tail++] = right
                    }
                }
                if (cy > 0) {
                    val up = cur - w
                    if (!binary[up] && !visited[up]) {
                        visited[up] = true
                        queue[tail++] = up
                    }
                }
                if (cy + 1 < h) {
                    val down = cur + w
                    if (!binary[down] && !visited[down]) {
                        visited[down] = true
                        queue[tail++] = down
                    }
                }
            }
            if (!touchesBorder && tail <= maxHoleCount) {
                for (k in 0 until tail) {
                    val p = queue[k]
                    out[p] = 255.toByte()
                }
            }
        }

        return SoftMaskBuffer(w, h, out)
    }

    /**
     * Composites manual Add (`erase = false`) and Erase (`erase = true`) capsule brush strokes
     * sequentially onto [baseMask] without modifying the input buffer.
     */
    fun applyRefinementStrokes(
        baseMask: SoftMaskBuffer,
        strokes: List<MaskRefinementStroke>,
    ): SoftMaskBuffer {
        if (strokes.isEmpty()) return baseMask
        val w = baseMask.width
        val h = baseMask.height
        val working = FloatArray(w * h) { i -> (baseMask.alpha[i].toInt() and 0xFF) / 255f }
        val minDim = min(w, h).toFloat().coerceAtLeast(1f)
        val maxX = (w - 1).coerceAtLeast(1).toFloat()
        val maxY = (h - 1).coerceAtLeast(1).toFloat()

        for (rawStroke in strokes) {
            val stroke = rawStroke.validated()
            val pts = stroke.points
            if (pts.isEmpty()) continue
            val radiusPx = (stroke.radius * minDim).coerceAtLeast(2f)
            val innerFrac = (1f - stroke.feather).coerceIn(0f, 0.92f)

            for (segIdx in pts.indices) {
                val p0 = pts[segIdx]
                val p1 = if (segIdx + 1 < pts.size) pts[segIdx + 1] else p0
                paintSegment(
                    working = working,
                    width = w,
                    height = h,
                    ax = p0.x * maxX,
                    ay = p0.y * maxY,
                    bx = p1.x * maxX,
                    by = p1.y * maxY,
                    radiusPx = radiusPx,
                    innerFraction = innerFrac,
                    erase = stroke.erase,
                )
            }
        }

        val outBytes = ByteArray(w * h) { i ->
            (working[i].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte()
        }
        return SoftMaskBuffer(w, h, outBytes)
    }

    private fun paintSegment(
        working: FloatArray,
        width: Int,
        height: Int,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        radiusPx: Float,
        innerFraction: Float,
        erase: Boolean,
    ) {
        val minX = floor(min(ax, bx) - radiusPx).toInt().coerceIn(0, width - 1)
        val maxX = ceil(max(ax, bx) + radiusPx).toInt().coerceIn(0, width - 1)
        val minY = floor(min(ay, by) - radiusPx).toInt().coerceIn(0, height - 1)
        val maxY = ceil(max(ay, by) + radiusPx).toInt().coerceIn(0, height - 1)

        val abx = bx - ax
        val aby = by - ay
        val abLenSq = abx * abx + aby * aby

        for (y in minY..maxY) {
            val rowOff = y * width
            for (x in minX..maxX) {
                val distSq = if (abLenSq <= 1e-6f) {
                    val dx = x - ax
                    val dy = y - ay
                    dx * dx + dy * dy
                } else {
                    val t = (((x - ax) * abx + (y - ay) * aby) / abLenSq).coerceIn(0f, 1f)
                    val px = ax + abx * t
                    val py = ay + aby * t
                    val dx = x - px
                    val dy = y - py
                    dx * dx + dy * dy
                }
                if (distSq > radiusPx * radiusPx) continue
                val normDist = sqrt(distSq) / radiusPx
                val weight = if (normDist <= innerFraction) {
                    1f
                } else {
                    val edgeT = ((normDist - innerFraction) / (1f - innerFraction).coerceAtLeast(1e-4f))
                        .coerceIn(0f, 1f)
                    1f - edgeT * edgeT * (3f - 2f * edgeT)
                }

                val idx = rowOff + x
                val cur = working[idx]
                working[idx] = if (erase) {
                    cur * (1f - weight)
                } else {
                    max(cur, weight)
                }
            }
        }
    }
}
