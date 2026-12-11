package com.craftexpress.app.editing.face

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import com.craftexpress.app.editing.ai.InferenceAccelerator
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

sealed class FaceDetectionResult {
    data class Success(
        val faces: List<DetectedFace>,
        val accelerator: InferenceAccelerator,
        val backendLabel: String,
    ) : FaceDetectionResult()

    data class Unavailable(val reason: String) : FaceDetectionResult()
}

interface FaceLandmarkEngine {
    val accelerator: InferenceAccelerator
    val backendLabel: String
    suspend fun detectFaces(bitmap: Bitmap): FaceDetectionResult
    fun releaseResources() {}
}

class NoOpFaceLandmarkEngine(
    private val presetFaces: List<DetectedFace> = emptyList(),
) : FaceLandmarkEngine {
    override val accelerator: InferenceAccelerator = InferenceAccelerator.CPU_XNNPACK
    override val backendLabel: String = "Disabled (No-Op)"

    override suspend fun detectFaces(bitmap: Bitmap): FaceDetectionResult =
        FaceDetectionResult.Success(
            faces = presetFaces,
            accelerator = accelerator,
            backendLabel = backendLabel,
        )
}

/**
 * Pure-Kotlin helpers for face detection hardening:
 * - Multi-pass 15% dark-border padded retry with exact `[0..1]` landmark unmapping
 * - Low-luminance (`< 0.18`) temporary gamma lift (`0.60`) without mutating source pixels
 * - GPU-to-CPU silent-zero fallback orchestration
 */
internal object FaceDetectionHardening {
    const val DETECTION_MAX_EDGE_PX: Int = 768
    const val MIN_FACE_DETECTION_CONFIDENCE: Float = 0.35f
    const val MIN_FACE_PRESENCE_CONFIDENCE: Float = 0.35f
    const val MIN_TRACKING_CONFIDENCE: Float = 0.35f
    const val BORDER_PADDING_FRACTION: Float = 0.15f
    const val LOW_LUMA_MEDIAN_THRESHOLD: Float = 0.18f
    const val DARK_PORTRAIT_GAMMA: Float = 0.60f

    data class MultiPassOutcome<T>(
        val faces: List<T>,
        val usedPaddedBorder: Boolean,
        val switchedToCpu: Boolean,
    )

    fun computePaddingPx(
        width: Int,
        height: Int,
        fraction: Float = BORDER_PADDING_FRACTION,
    ): Pair<Int, Int> {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val padX = (safeW * fraction).roundToInt().coerceAtLeast(1)
        val padY = (safeH * fraction).roundToInt().coerceAtLeast(1)
        return padX to padY
    }

    fun unmapPaddedCoordinate(
        paddedNorm: Float,
        originalSize: Int,
        padPx: Int,
    ): Float {
        if (originalSize <= 0) return 0f
        val paddedSize = (originalSize + 2 * padPx).toFloat()
        val pixelPos = paddedNorm * paddedSize
        return ((pixelPos - padPx) / originalSize.toFloat()).coerceIn(0f, 1f)
    }

    fun unmapPaddedPoint(
        point: NormalizedPoint,
        origW: Int,
        origH: Int,
        padX: Int,
        padY: Int,
    ): NormalizedPoint = NormalizedPoint(
        x = unmapPaddedCoordinate(point.x, origW, padX),
        y = unmapPaddedCoordinate(point.y, origH, padY),
    )

    fun unmapPaddedFace(
        face: DetectedFace,
        origW: Int,
        origH: Int,
        padX: Int,
        padY: Int,
    ): DetectedFace {
        val origMin = min(origW, origH).coerceAtLeast(1).toFloat()
        val paddedMin = min(origW + 2 * padX, origH + 2 * padY).coerceAtLeast(1).toFloat()
        val radiusScale = paddedMin / origMin

        return face.copy(
            boundsLeft = unmapPaddedCoordinate(face.boundsLeft, origW, padX),
            boundsTop = unmapPaddedCoordinate(face.boundsTop, origH, padY),
            boundsRight = unmapPaddedCoordinate(face.boundsRight, origW, padX),
            boundsBottom = unmapPaddedCoordinate(face.boundsBottom, origH, padY),
            leftEyeCenter = unmapPaddedPoint(face.leftEyeCenter, origW, origH, padX, padY),
            leftEyeRadius = (face.leftEyeRadius * radiusScale).coerceIn(0.012f, 0.45f),
            rightEyeCenter = unmapPaddedPoint(face.rightEyeCenter, origW, origH, padX, padY),
            rightEyeRadius = (face.rightEyeRadius * radiusScale).coerceIn(0.012f, 0.45f),
            noseBridge = unmapPaddedPoint(face.noseBridge, origW, origH, padX, padY),
            noseTip = unmapPaddedPoint(face.noseTip, origW, origH, padX, padY),
            noseLeftWing = unmapPaddedPoint(face.noseLeftWing, origW, origH, padX, padY),
            noseRightWing = unmapPaddedPoint(face.noseRightWing, origW, origH, padX, padY),
            mouthCenter = unmapPaddedPoint(face.mouthCenter, origW, origH, padX, padY),
            mouthLeftCorner = unmapPaddedPoint(face.mouthLeftCorner, origW, origH, padX, padY),
            mouthRightCorner = unmapPaddedPoint(face.mouthRightCorner, origW, origH, padX, padY),
            mouthUpperLip = unmapPaddedPoint(face.mouthUpperLip, origW, origH, padX, padY),
            mouthLowerLip = unmapPaddedPoint(face.mouthLowerLip, origW, origH, padX, padY),
            leftJawContour = face.leftJawContour.map { unmapPaddedPoint(it, origW, origH, padX, padY) },
            rightJawContour = face.rightJawContour.map { unmapPaddedPoint(it, origW, origH, padX, padY) },
            chinTip = unmapPaddedPoint(face.chinTip, origW, origH, padX, padY),
            faceOvalContour = face.faceOvalContour.map { unmapPaddedPoint(it, origW, origH, padX, padY) },
        )
    }

    fun computeSampledMedianLuminance(pixels: IntArray): Float {
        if (pixels.isEmpty()) return 0.5f
        val histogram = IntArray(256)
        val stride = (pixels.size / 16_384).coerceAtLeast(1)
        var sampled = 0
        var i = 0
        while (i < pixels.size) {
            val argb = pixels[i]
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            val luma = ((54 * r + 183 * g + 19 * b) ushr 8).coerceIn(0, 255)
            histogram[luma]++
            sampled++
            i += stride
        }
        val target = (sampled + 1) / 2
        var cumulative = 0
        for (bin in 0 until 256) {
            cumulative += histogram[bin]
            if (cumulative >= target) {
                return bin / 255f
            }
        }
        return 1f
    }

    /**
     * Returns a newly allocated gamma-lifted pixel buffer when [sourcePixels] has median
     * luminance below [threshold]. Never mutates [sourcePixels].
     */
    fun applyGammaLiftIfDark(
        sourcePixels: IntArray,
        threshold: Float = LOW_LUMA_MEDIAN_THRESHOLD,
        gamma: Float = DARK_PORTRAIT_GAMMA,
    ): Pair<IntArray, Boolean> {
        if (sourcePixels.isEmpty()) return sourcePixels to false
        val median = computeSampledMedianLuminance(sourcePixels)
        if (median >= threshold) return sourcePixels to false

        val lut = IntArray(256) { idx ->
            if (idx == 0) 0 else ((idx / 255f).pow(gamma) * 255f).roundToInt().coerceIn(0, 255)
        }
        val lifted = IntArray(sourcePixels.size)
        for (i in sourcePixels.indices) {
            val argb = sourcePixels[i]
            val a = argb and -0x1000000
            val r = lut[(argb ushr 16) and 0xFF]
            val g = lut[(argb ushr 8) and 0xFF]
            val b = lut[argb and 0xFF]
            lifted[i] = a or (r shl 16) or (g shl 8) or b
        }
        return lifted to true
    }

    inline fun <T> runMultiPassFallback(
        isGpuActive: Boolean,
        runPass1Primary: () -> List<T>,
        runPass2PaddedPrimary: () -> List<T>,
        runCpuFallback: () -> Pair<List<T>, Boolean>?,
    ): MultiPassOutcome<T> {
        val pass1 = runPass1Primary()
        if (pass1.isNotEmpty()) {
            return MultiPassOutcome(faces = pass1, usedPaddedBorder = false, switchedToCpu = false)
        }
        val pass2 = runPass2PaddedPrimary()
        if (pass2.isNotEmpty()) {
            return MultiPassOutcome(faces = pass2, usedPaddedBorder = true, switchedToCpu = false)
        }
        if (isGpuActive) {
            val cpuResult = runCpuFallback()
            if (cpuResult != null && cpuResult.first.isNotEmpty()) {
                return MultiPassOutcome(
                    faces = cpuResult.first,
                    usedPaddedBorder = cpuResult.second,
                    switchedToCpu = true,
                )
            }
        }
        return MultiPassOutcome(faces = emptyList(), usedPaddedBorder = false, switchedToCpu = false)
    }
}

/**
 * Offline MediaPipe FaceLandmarker (`face_landmarker.task`, Apache-2.0) producing 478 normalized
 * landmarks per portrait face, running on GPU with multi-pass padded retry, low-luma lift,
 * silent-zero GPU-to-CPU fallback, and strict 4 GB RAM bounding.
 */
class MediaPipeFaceLandmarkEngine(
    context: Context,
) : FaceLandmarkEngine {

    private val appContext = context.applicationContext
    private val mutex = Mutex()

    @Volatile
    private var landmarker: FaceLandmarker? = null

    @Volatile
    private var initAttempted: Boolean = false

    @Volatile
    private var cpuFallbackAttempted: Boolean = false

    @Volatile
    private var resolvedAccelerator: InferenceAccelerator = InferenceAccelerator.CPU_XNNPACK

    @Volatile
    private var resolvedLabel: String = "MediaPipe FaceLandmarker"

    val isInitialized: Boolean
        get() = landmarker != null

    override val accelerator: InferenceAccelerator
        get() = resolvedAccelerator

    override val backendLabel: String
        get() = resolvedLabel

    override suspend fun detectFaces(bitmap: Bitmap): FaceDetectionResult {
        return withContext(Dispatchers.Default) {
            mutex.withLock {
                ensureInitialized()
                val active = landmarker
                    ?: return@withLock FaceDetectionResult.Unavailable("Face landmarker failed to initialize")

                val (boundedW, boundedH) = SoftMaskBuffer.computeBoundedDimensions(
                    bitmap.width,
                    bitmap.height,
                    maxEdge = FaceDetectionHardening.DETECTION_MAX_EDGE_PX,
                )
                val inputBitmap = prepareArgb8888Bitmap(bitmap, boundedW, boundedH)
                val lumaBoostedBitmap = createLumaBoostedBitmapIfNeeded(inputBitmap)
                val detectionBitmap = lumaBoostedBitmap ?: inputBitmap

                try {
                    val outcome = FaceDetectionHardening.runMultiPassFallback(
                        isGpuActive = resolvedAccelerator == InferenceAccelerator.GPU,
                        runPass1Primary = { detectSinglePassSafe(active, detectionBitmap) },
                        runPass2PaddedPrimary = { detectWithBorderPadding(active, detectionBitmap) },
                        runCpuFallback = {
                            val cpuEngine = switchToCpuFallbackLocked() ?: return@runMultiPassFallback null
                            val cpuPass1 = detectSinglePassSafe(cpuEngine, detectionBitmap)
                            if (cpuPass1.isNotEmpty()) {
                                cpuPass1 to false
                            } else {
                                detectWithBorderPadding(cpuEngine, detectionBitmap) to true
                            }
                        },
                    )

                    FaceDetectionResult.Success(
                        faces = outcome.faces,
                        accelerator = resolvedAccelerator,
                        backendLabel = resolvedLabel,
                    )
                } catch (t: Throwable) {
                    FaceDetectionResult.Unavailable(t.message ?: "Face detection error")
                } finally {
                    if (lumaBoostedBitmap != null && !lumaBoostedBitmap.isRecycled) {
                        lumaBoostedBitmap.recycle()
                    }
                    if (inputBitmap !== bitmap && !inputBitmap.isRecycled) {
                        inputBitmap.recycle()
                    }
                }
            }
        }
    }

    override fun releaseResources() {
        landmarker?.close()
        landmarker = null
        initAttempted = false
        cpuFallbackAttempted = false
    }

    private fun ensureInitialized() {
        if (initAttempted) return
        initAttempted = true
        landmarker = tryCreate(Delegate.GPU)?.also {
            resolvedAccelerator = InferenceAccelerator.GPU
            resolvedLabel = "GPU (MediaPipe FaceMesh)"
        } ?: tryCreate(Delegate.CPU)?.also {
            resolvedAccelerator = InferenceAccelerator.CPU_XNNPACK
            resolvedLabel = "CPU (MediaPipe FaceMesh)"
            cpuFallbackAttempted = true
        }
    }

    private fun switchToCpuFallbackLocked(): FaceLandmarker? {
        if (resolvedAccelerator == InferenceAccelerator.CPU_XNNPACK) return landmarker
        if (cpuFallbackAttempted) return null
        cpuFallbackAttempted = true
        val cpuLandmarker = tryCreate(Delegate.CPU) ?: return null
        landmarker?.close()
        landmarker = cpuLandmarker
        resolvedAccelerator = InferenceAccelerator.CPU_XNNPACK
        resolvedLabel = "CPU (MediaPipe FaceMesh)"
        return cpuLandmarker
    }

    private fun tryCreate(delegate: Delegate): FaceLandmarker? {
        return try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(MODEL_ASSET_PATH)
                .setDelegate(delegate)
                .build()
            val options = FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.IMAGE)
                .setNumFaces(MAX_DETECTED_FACES)
                .setMinFaceDetectionConfidence(FaceDetectionHardening.MIN_FACE_DETECTION_CONFIDENCE)
                .setMinFacePresenceConfidence(FaceDetectionHardening.MIN_FACE_PRESENCE_CONFIDENCE)
                .setMinTrackingConfidence(FaceDetectionHardening.MIN_TRACKING_CONFIDENCE)
                .build()
            FaceLandmarker.createFromOptions(appContext, options)
        } catch (_: Throwable) {
            null
        }
    }

    private fun detectSinglePassSafe(
        engine: FaceLandmarker,
        bitmap: Bitmap,
    ): List<DetectedFace> = try {
        val mpImage = BitmapImageBuilder(bitmap).build()
        val result = engine.detect(mpImage)
        result.faceLandmarks().mapIndexedNotNull { index, landmarks ->
            buildDetectedFace(index, landmarks)
        }
    } catch (_: Throwable) {
        emptyList()
    }

    private fun detectWithBorderPadding(
        engine: FaceLandmarker,
        bitmap: Bitmap,
    ): List<DetectedFace> {
        val origW = bitmap.width
        val origH = bitmap.height
        if (origW <= 0 || origH <= 0) return emptyList()

        val (padX, padY) = FaceDetectionHardening.computePaddingPx(origW, origH)
        val paddedW = origW + 2 * padX
        val paddedH = origH + 2 * padY
        val paddedBitmap = createBitmap(paddedW, paddedH)
        return try {
            val canvas = Canvas(paddedBitmap)
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(bitmap, padX.toFloat(), padY.toFloat(), null)
            val detected = detectSinglePassSafe(engine, paddedBitmap)
            detected.map { face ->
                FaceDetectionHardening.unmapPaddedFace(face, origW, origH, padX, padY)
            }
        } finally {
            if (!paddedBitmap.isRecycled) {
                paddedBitmap.recycle()
            }
        }
    }

    private fun createLumaBoostedBitmapIfNeeded(source: Bitmap): Bitmap? {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val (liftedPixels, didBoost) = FaceDetectionHardening.applyGammaLiftIfDark(pixels)
        if (!didBoost) return null
        val boosted = createBitmap(w, h)
        boosted.setPixels(liftedPixels, 0, w, 0, 0, w, h)
        return boosted
    }

    private fun buildDetectedFace(
        index: Int,
        landmarks: List<NormalizedLandmark>,
    ): DetectedFace? {
        if (landmarks.size < MIN_LANDMARKS_REQUIRED) return null

        fun pt(idx: Int): NormalizedPoint {
            val lm = landmarks[idx.coerceIn(0, landmarks.lastIndex)]
            return NormalizedPoint(lm.x().coerceIn(0f, 1f), lm.y().coerceIn(0f, 1f))
        }

        var minX = 1f
        var maxX = 0f
        var minY = 1f
        var maxY = 0f
        for (lm in landmarks) {
            minX = min(minX, lm.x().coerceIn(0f, 1f))
            maxX = max(maxX, lm.x().coerceIn(0f, 1f))
            minY = min(minY, lm.y().coerceIn(0f, 1f))
            maxY = max(maxY, lm.y().coerceIn(0f, 1f))
        }

        val leftEyeIndices = intArrayOf(33, 133, 159, 145)
        val rightEyeIndices = intArrayOf(362, 263, 386, 374)

        val leftEyeCenter = if (landmarks.size > 468) pt(468) else averagePoints(leftEyeIndices.map(::pt))
        val rightEyeCenter = if (landmarks.size > 473) pt(473) else averagePoints(rightEyeIndices.map(::pt))

        val lOuter = pt(33)
        val lInner = pt(133)
        val leftEyeRadius = (hypot(lInner.x - lOuter.x, lInner.y - lOuter.y) * 0.52f).coerceAtLeast(0.012f)

        val rInner = pt(362)
        val rOuter = pt(263)
        val rightEyeRadius = (hypot(rOuter.x - rInner.x, rOuter.y - rInner.y) * 0.52f).coerceAtLeast(0.012f)

        val noseBridge = pt(6)
        val noseTip = pt(1)
        val noseLeftWing = pt(129)
        val noseRightWing = pt(358)

        val mouthLeft = pt(61)
        val mouthRight = pt(291)
        val mouthUpper = pt(0)
        val mouthLower = pt(17)
        val mouthCenter = averagePoints(listOf(mouthLeft, mouthRight, mouthUpper, mouthLower))

        val leftJaw = LEFT_JAW_INDICES.map(::pt)
        val rightJaw = RIGHT_JAW_INDICES.map(::pt)
        val chin = pt(152)
        val oval = FACE_OVAL_INDICES.map(::pt)

        return DetectedFace(
            index = index,
            boundsLeft = minX,
            boundsTop = minY,
            boundsRight = maxX,
            boundsBottom = maxY,
            leftEyeCenter = leftEyeCenter,
            leftEyeRadius = leftEyeRadius,
            rightEyeCenter = rightEyeCenter,
            rightEyeRadius = rightEyeRadius,
            noseBridge = noseBridge,
            noseTip = noseTip,
            noseLeftWing = noseLeftWing,
            noseRightWing = noseRightWing,
            mouthCenter = mouthCenter,
            mouthLeftCorner = mouthLeft,
            mouthRightCorner = mouthRight,
            mouthUpperLip = mouthUpper,
            mouthLowerLip = mouthLower,
            leftJawContour = leftJaw,
            rightJawContour = rightJaw,
            chinTip = chin,
            faceOvalContour = oval,
        )
    }

    private fun averagePoints(points: List<NormalizedPoint>): NormalizedPoint {
        var sx = 0f
        var sy = 0f
        for (p in points) {
            sx += p.x
            sy += p.y
        }
        val n = points.size.coerceAtLeast(1)
        return NormalizedPoint((sx / n).coerceIn(0f, 1f), (sy / n).coerceIn(0f, 1f))
    }

    private fun prepareArgb8888Bitmap(source: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val scaled = if (source.width == targetW && source.height == targetH) {
            source
        } else {
            source.scale(targetW, targetH)
        }
        if (scaled.config == Bitmap.Config.ARGB_8888 &&
            AndroidColorSpaceBridge.toWorkingColorSpaceOrDefault(scaled.colorSpace) ==
            WorkingColorSpace.SRGB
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
        const val MODEL_ASSET_PATH: String = "models/face_landmarker.task"
        private const val MAX_DETECTED_FACES: Int = 4
        private const val MIN_LANDMARKS_REQUIRED: Int = 468

        private val LEFT_JAW_INDICES = intArrayOf(234, 93, 132, 58, 172, 136, 150, 149, 176, 148)
        private val RIGHT_JAW_INDICES = intArrayOf(454, 323, 361, 288, 397, 365, 379, 378, 400, 377)
        private val FACE_OVAL_INDICES = intArrayOf(
            10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288,
            397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136,
            172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109,
        )
    }
}
