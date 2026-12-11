package com.craftexpress.app.editing.ai

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.masking.MaskPromptPoint
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.components.containers.NormalizedKeypoint
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.interactivesegmenter.InteractiveSegmenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Interactive point-prompted object segmentation engine.
 *
 * Allows users to tap `+` include or `-` exclude points anywhere in the frame to isolate specific
 * objects instead of only full-frame subject segmentation.
 */
interface InteractiveObjectMaskEngine {
    val accelerator: InferenceAccelerator
    val backendLabel: String

    suspend fun segmentByPoints(
        bitmap: Bitmap,
        promptPoints: List<MaskPromptPoint>,
        feather: Float = MaskingAdjustments.DEFAULT_FEATHER,
    ): SubjectMaskResult

    fun releaseResources() {}
}

/**
 * Pure Kotlin deterministic seeded color+spatial interactive segmenter used both for JVM unit tests
 * and as a fast zero-native-crash fallback if GPU/CPU MediaPipe delegates cannot initialize.
 */
class ColorGuidedInteractiveMaskEngine : InteractiveObjectMaskEngine {

    override val accelerator: InferenceAccelerator = InferenceAccelerator.CPU_SALIENCY_FALLBACK
    override val backendLabel: String = "Color-Guided Interactive"

    override suspend fun segmentByPoints(
        bitmap: Bitmap,
        promptPoints: List<MaskPromptPoint>,
        feather: Float,
    ): SubjectMaskResult {
        val (w, h) = SoftMaskBuffer.computeBoundedDimensions(bitmap.width, bitmap.height)
        val scaled = if (bitmap.width == w && bitmap.height == h) bitmap else bitmap.scale(w, h)
        val pixels = IntArray(w * h)
        try {
            AndroidColorSpaceBridge.withNativePixelAccess(scaled) {
                scaled.getPixels(pixels, 0, w, 0, 0, w, h)
            }
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) {
                scaled.recycle()
            }
        }
        val mask = segmentPixels(pixels, w, h, promptPoints)
        return SubjectMaskResult(
            mask = mask,
            accelerator = accelerator,
            subjectCoverage = mask.coverage(),
        )
    }

    companion object {
        fun segmentPixels(
            pixels: IntArray,
            width: Int,
            height: Int,
            promptPoints: List<MaskPromptPoint>,
        ): SoftMaskBuffer {
            val total = width * height
            val validPrompts = promptPoints.map { it.validated() }
            val positives = validPrompts.filter { it.positive }
            if (positives.isEmpty() || total <= 0 || pixels.size < total) {
                return SoftMaskBuffer.createEmpty(width.coerceAtLeast(1), height.coerceAtLeast(1))
            }
            val negatives = validPrompts.filter { !it.positive }
            val maxX = (width - 1).coerceAtLeast(1)
            val maxY = (height - 1).coerceAtLeast(1)

            // Sample anchor RGB around each prompt point (3x3 neighborhood average).
            data class Anchor(
                val px: Int,
                val py: Int,
                val r: Float,
                val g: Float,
                val b: Float,
            )

            fun buildAnchor(pt: MaskPromptPoint): Anchor {
                val cx = (pt.x * maxX).roundToInt().coerceIn(0, width - 1)
                val cy = (pt.y * maxY).roundToInt().coerceIn(0, height - 1)
                var sr = 0f
                var sg = 0f
                var sb = 0f
                var cnt = 0
                for (dy in -1..1) {
                    val yy = (cy + dy).coerceIn(0, height - 1)
                    for (dx in -1..1) {
                        val xx = (cx + dx).coerceIn(0, width - 1)
                        val argb = pixels[yy * width + xx]
                        sr += ((argb ushr 16) and 0xFF) / 255f
                        sg += ((argb ushr 8) and 0xFF) / 255f
                        sb += (argb and 0xFF) / 255f
                        cnt++
                    }
                }
                return Anchor(cx, cy, sr / cnt, sg / cnt, sb / cnt)
            }

            val posAnchors = positives.map(::buildAnchor)
            val negAnchors = negatives.map(::buildAnchor)

            val spatialSigma = max(width, height) * 0.42f
            val invTwoSpatialSq = 1f / (2f * spatialSigma * spatialSigma).coerceAtLeast(1f)
            val colorSigma = 0.24f
            val invTwoColorSq = 1f / (2f * colorSigma * colorSigma)

            val probs = FloatArray(total)
            for (y in 0 until height) {
                val rowOff = y * width
                for (x in 0 until width) {
                    val idx = rowOff + x
                    val argb = pixels[idx]
                    val r = ((argb ushr 16) and 0xFF) / 255f
                    val g = ((argb ushr 8) and 0xFF) / 255f
                    val b = (argb and 0xFF) / 255f

                    var bestPos = 0f
                    for (anc in posAnchors) {
                        val dr = r - anc.r
                        val dg = g - anc.g
                        val db = b - anc.b
                        val colorDistSq = dr * dr + dg * dg + db * db
                        val dx = (x - anc.px).toFloat()
                        val dy = (y - anc.py).toFloat()
                        val spatialW = exp(-(dx * dx + dy * dy) * invTwoSpatialSq)
                        val colorW = exp(-colorDistSq * invTwoColorSq)
                        val score = (colorW * (0.35f + 0.65f * spatialW)).coerceIn(0f, 1f)
                        if (score > bestPos) bestPos = score
                    }

                    var bestNeg = 0f
                    for (anc in negAnchors) {
                        val dr = r - anc.r
                        val dg = g - anc.g
                        val db = b - anc.b
                        val colorDistSq = dr * dr + dg * dg + db * db
                        val dx = (x - anc.px).toFloat()
                        val dy = (y - anc.py).toFloat()
                        val spatialW = exp(-(dx * dx + dy * dy) * (invTwoSpatialSq * 1.4f))
                        val colorW = exp(-colorDistSq * (invTwoColorSq * 0.9f))
                        val score = (colorW * (0.4f + 0.6f * spatialW)).coerceIn(0f, 1f)
                        if (score > bestNeg) bestNeg = score
                    }

                    val combined = if (negAnchors.isEmpty()) {
                        bestPos
                    } else {
                        (bestPos * (1f - bestNeg * 0.95f)).coerceIn(0f, 1f)
                    }
                    // Boost core confidence around > 0.55 so touched object receives clean foreground alpha.
                    probs[idx] = if (combined > 0.42f) {
                        ((combined - 0.42f) / 0.58f * 0.6f + 0.4f).coerceIn(0f, 1f)
                    } else {
                        (combined * 0.55f).coerceIn(0f, 1f)
                    }
                }
            }

            // Connected geodesic pass from positive taps so disconnected identically colored regions
            // far away from the tap get gently damped.
            val visited = BooleanArray(total)
            val queue = IntArray(total)
            val reachable = BooleanArray(total)
            var head = 0
            var tail = 0
            for (anc in posAnchors) {
                val p = anc.py * width + anc.px
                if (!visited[p]) {
                    visited[p] = true
                    reachable[p] = true
                    queue[tail++] = p
                }
            }
            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % width
                val cy = cur / width
                fun tryPush(nextIdx: Int) {
                    if (!visited[nextIdx] && probs[nextIdx] >= 0.40f) {
                        visited[nextIdx] = true
                        reachable[nextIdx] = true
                        queue[tail++] = nextIdx
                    }
                }
                if (cx > 0) tryPush(cur - 1)
                if (cx + 1 < width) tryPush(cur + 1)
                if (cy > 0) tryPush(cur - width)
                if (cy + 1 < height) tryPush(cur + width)
            }

            val outBytes = ByteArray(total) { i ->
                val v = if (reachable[i]) max(probs[i], 0.55f) else min(probs[i] * 0.35f, 0.3f)
                (v.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
            return SoftMaskBuffer(width, height, outBytes)
        }
    }
}

/**
 * Offline MediaPipe Interactive Segmenter (`magic_touch.tflite`, Apache-2.0) backed by GPU with
 * automatic CPU fallback and safe lifecycle resource disposal.
 */
class MediaPipeInteractiveObjectMaskEngine(
    context: Context,
) : InteractiveObjectMaskEngine {

    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private val fallback = ColorGuidedInteractiveMaskEngine()

    @Volatile
    private var segmenter: InteractiveSegmenter? = null

    @Volatile
    private var resolvedAccelerator: InferenceAccelerator = InferenceAccelerator.CPU_XNNPACK

    @Volatile
    private var resolvedLabel: String = "MediaPipe MagicTouch"

    @Volatile
    private var initAttempted: Boolean = false

    val isInitialized: Boolean
        get() = segmenter != null

    override val accelerator: InferenceAccelerator
        get() = resolvedAccelerator

    override val backendLabel: String
        get() = resolvedLabel

    override suspend fun segmentByPoints(
        bitmap: Bitmap,
        promptPoints: List<MaskPromptPoint>,
        feather: Float,
    ): SubjectMaskResult {
        val validPrompts = promptPoints.map { it.validated() }
        val positives = validPrompts.filter { it.positive }
        if (positives.isEmpty()) {
            val (w, h) = SoftMaskBuffer.computeBoundedDimensions(bitmap.width, bitmap.height)
            val emptyMask = SoftMaskBuffer.createEmpty(w, h)
            return SubjectMaskResult(
                mask = emptyMask,
                accelerator = accelerator,
                subjectCoverage = 0f,
            )
        }

        return withContext(Dispatchers.Default) {
            mutex.withLock {
                ensureInitialized()
                val activeSegmenter = segmenter
                if (activeSegmenter == null) {
                    return@withLock fallback.segmentByPoints(bitmap, validPrompts, feather)
                }

                val (boundedW, boundedH) = SoftMaskBuffer.computeBoundedDimensions(
                    bitmap.width,
                    bitmap.height,
                )
                val inputBitmap = prepareArgb8888Bitmap(bitmap, boundedW, boundedH)
                val result = runWithSegmenter(
                    activeSegmenter = activeSegmenter,
                    sourceBitmap = bitmap,
                    inputBitmap = inputBitmap,
                    boundedW = boundedW,
                    boundedH = boundedH,
                    positives = positives,
                    validPrompts = validPrompts,
                )
                result ?: fallback.segmentByPoints(bitmap, validPrompts, feather)
            }
        }
    }

    private fun runWithSegmenter(
        activeSegmenter: InteractiveSegmenter,
        sourceBitmap: Bitmap,
        inputBitmap: Bitmap,
        boundedW: Int,
        boundedH: Int,
        positives: List<MaskPromptPoint>,
        validPrompts: List<MaskPromptPoint>,
    ): SubjectMaskResult? {
        try {
            val mpImage = BitmapImageBuilder(inputBitmap).build()
            val posAccumulator = FloatArray(boundedW * boundedH)
            var anySuccess = false

            for (pt in positives) {
                val roi = InteractiveSegmenter.RegionOfInterest.create(
                    NormalizedKeypoint.create(pt.x, pt.y),
                )
                val result = activeSegmenter.segment(mpImage, roi)
                val maskFloats = extractMaskFloats(result, pt, boundedW, boundedH) ?: continue
                anySuccess = true
                for (i in posAccumulator.indices) {
                    posAccumulator[i] = max(posAccumulator[i], maskFloats[i])
                }
            }

            if (!anySuccess) {
                return null
            }

            // Require positive foreground confidence at the tapped coordinates; otherwise let color-guided fallback handle it.
            val tapAlpha = positives.maxOf { pt ->
                val tx = (pt.x * (boundedW - 1)).roundToInt().coerceIn(0, boundedW - 1)
                val ty = (pt.y * (boundedH - 1)).roundToInt().coerceIn(0, boundedH - 1)
                posAccumulator[ty * boundedW + tx]
            }
            if (tapAlpha < 0.35f) {
                return null
            }

            val negatives = validPrompts.filter { !it.positive }
            for (pt in negatives) {
                val roi = InteractiveSegmenter.RegionOfInterest.create(
                    NormalizedKeypoint.create(pt.x, pt.y),
                )
                val result = activeSegmenter.segment(mpImage, roi)
                val negFloats = extractMaskFloats(result, pt, boundedW, boundedH) ?: continue
                for (i in posAccumulator.indices) {
                    posAccumulator[i] = (posAccumulator[i] * (1f - negFloats[i])).coerceIn(0f, 1f)
                }
            }

            val bytes = ByteArray(posAccumulator.size) { i ->
                (posAccumulator[i].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
            val mask = SoftMaskBuffer(boundedW, boundedH, bytes)
            return SubjectMaskResult(
                mask = mask,
                accelerator = resolvedAccelerator,
                subjectCoverage = mask.coverage(),
            )
        } catch (_: Throwable) {
            return null
        } finally {
            if (inputBitmap !== sourceBitmap && !inputBitmap.isRecycled) {
                inputBitmap.recycle()
            }
        }
    }

    override fun releaseResources() {
        segmenter?.close()
        segmenter = null
        initAttempted = false
    }

    private fun ensureInitialized() {
        if (initAttempted) return
        initAttempted = true
        // Use CPU XNNPACK directly for magic_touch to avoid Mali/Adreno GL postprocessor artifacts and shader warmup stalls.
        segmenter = tryCreateSegmenter(Delegate.CPU)?.also {
            resolvedAccelerator = InferenceAccelerator.CPU_XNNPACK
            resolvedLabel = "CPU (MediaPipe MagicTouch)"
        }
    }

    private fun tryCreateSegmenter(delegate: Delegate): InteractiveSegmenter? {
        return try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(MODEL_ASSET_PATH)
                .setDelegate(delegate)
                .build()
            val options = InteractiveSegmenter.InteractiveSegmenterOptions.builder()
                .setBaseOptions(baseOptions)
                .setOutputConfidenceMasks(true)
                .setOutputCategoryMask(true)
                .build()
            InteractiveSegmenter.createFromOptions(appContext, options)
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractMaskFloats(
        result: com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenterResult,
        promptPoint: MaskPromptPoint,
        targetWidth: Int,
        targetHeight: Int,
    ): FloatArray? {
        val confOpt = result.confidenceMasks()
        if (confOpt.isPresent) {
            val list = confOpt.get()
            if (list.isNotEmpty()) {
                var chosenResampled: FloatArray? = null
                var chosenScore = Float.NEGATIVE_INFINITY
                val tx = (promptPoint.x * (targetWidth - 1)).roundToInt().coerceIn(0, targetWidth - 1)
                val ty = (promptPoint.y * (targetHeight - 1)).roundToInt().coerceIn(0, targetHeight - 1)

                // Check candidate channels in reverse order so foreground index [1] wins exact ties.
                for (chIdx in list.indices.reversed()) {
                    val img = list[chIdx]
                    val raw = readNormalizedConfidenceChannel(img)
                    val resampled = resampleFloatMask(raw, img.width, img.height, targetWidth, targetHeight)
                    val tapVal = resampled[ty * targetWidth + tx]
                    val cornerMean = (
                        resampled[0] +
                            resampled[targetWidth - 1] +
                            resampled[(targetHeight - 1) * targetWidth] +
                            resampled[targetHeight * targetWidth - 1]
                        ) * 0.25f
                    val score = tapVal - cornerMean * 0.5f
                    if (score > chosenScore) {
                        chosenScore = score
                        chosenResampled = resampled
                    }
                }
                if (chosenResampled != null) return chosenResampled
            }
        }
        val catOpt = result.categoryMask()
        if (catOpt.isPresent) {
            val catImage = catOpt.get()
            val bb = ByteBufferExtractor.extract(catImage).duplicate()
            bb.rewind()
            val mw = catImage.width
            val mh = catImage.height
            val raw = FloatArray(mw * mh) {
                val v = bb.get().toInt() and 0xFF
                if (v > 0) 1f else 0f
            }
            return resampleFloatMask(raw, mw, mh, targetWidth, targetHeight)
        }
        return null
    }

    private fun readNormalizedConfidenceChannel(
        mpImage: com.google.mediapipe.framework.image.MPImage,
    ): FloatArray {
        val byteBuf = ByteBufferExtractor.extract(mpImage)
            .duplicate()
            .order(ByteOrder.nativeOrder())
        byteBuf.rewind()
        val fb = byteBuf.asFloatBuffer()
        val raw = FloatArray(mpImage.width * mpImage.height)
        fb.get(raw)

        var looksLikeLogits = false
        for (v in raw) {
            if (v < -0.05f || v > 1.05f) {
                looksLikeLogits = true
                break
            }
        }
        if (looksLikeLogits) {
            for (i in raw.indices) {
                val clamped = raw[i].coerceIn(-40f, 40f)
                raw[i] = 1f / (1f + exp(-clamped))
            }
        } else {
            for (i in raw.indices) {
                raw[i] = raw[i].coerceIn(0f, 1f)
            }
        }
        return raw
    }

    private fun resampleFloatMask(
        raw: FloatArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
    ): FloatArray {
        if (srcW == dstW && srcH == dstH) return raw
        val out = FloatArray(dstW * dstH)
        val sxMax = (srcW - 1).coerceAtLeast(1)
        val syMax = (srcH - 1).coerceAtLeast(1)
        val dxMax = (dstW - 1).coerceAtLeast(1).toFloat()
        val dyMax = (dstH - 1).coerceAtLeast(1).toFloat()
        for (y in 0 until dstH) {
            val fy = (y / dyMax) * syMax
            val y0 = fy.toInt().coerceIn(0, syMax)
            val y1 = (y0 + 1).coerceIn(0, syMax)
            val ty = fy - y0
            val rowOff = y * dstW
            for (x in 0 until dstW) {
                val fx = (x / dxMax) * sxMax
                val x0 = fx.toInt().coerceIn(0, sxMax)
                val x1 = (x0 + 1).coerceIn(0, sxMax)
                val tx = fx - x0
                val top = raw[y0 * srcW + x0] + (raw[y0 * srcW + x1] - raw[y0 * srcW + x0]) * tx
                val bot = raw[y1 * srcW + x0] + (raw[y1 * srcW + x1] - raw[y1 * srcW + x0]) * tx
                out[rowOff + x] = (top + (bot - top) * ty).coerceIn(0f, 1f)
            }
        }
        return out
    }

    private fun prepareArgb8888Bitmap(source: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val scaled = if (source.width == targetW && source.height == targetH) {
            source
        } else {
            source.scale(targetW, targetH)
        }
        if (scaled.config == Bitmap.Config.ARGB_8888 &&
            AndroidColorSpaceBridge.toWorkingColorSpaceOrDefault(scaled.colorSpace) ==
            com.craftexpress.app.editing.color.WorkingColorSpace.SRGB
        ) {
            return scaled
        }
        val pixels = IntArray(targetW * targetH)
        AndroidColorSpaceBridge.withNativePixelAccess(scaled) {
            scaled.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
        }
        if (scaled !== source && !scaled.isRecycled) {
            scaled.recycle()
        }
        val copy = createBitmap(targetW, targetH)
        copy.setPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
        return copy
    }

    companion object {
        const val MODEL_ASSET_PATH: String = "models/magic_touch.tflite"
    }
}
