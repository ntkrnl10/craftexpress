package com.craftexpress.app.editing.depth

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.core.graphics.scale
import com.craftexpress.app.editing.ai.InferenceAccelerator
import com.craftexpress.app.editing.ai.SaliencySubjectMaskEngine
import com.craftexpress.app.editing.ai.SubjectMaskEngine
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.nnapi.NnApiDelegate
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.roundToInt

data class DepthEstimationResult(
    val depthMap: DepthMapBuffer,
    val accelerator: InferenceAccelerator,
    val backendLabel: String,
)

/**
 * Strictly offline, non-generative on-device monocular depth estimation interface.
 * Produces a bounded [DepthMapBuffer] (`1f` = closest foreground, `0f` = farthest background).
 */
interface DepthEstimationEngine {
    suspend fun estimateDepth(bitmap: Bitmap): DepthEstimationResult

    fun estimateDepthFromPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): DepthEstimationResult

    fun release()
}

/**
 * Deterministic pure-Kotlin fallback depth estimator combining [SubjectMaskEngine] foreground
 * confidence with vertical perspective prior and luminance-guided edge refinement.
 */
class HeuristicDepthEstimationEngine(
    private val subjectMaskEngine: SubjectMaskEngine = SaliencySubjectMaskEngine(),
) : DepthEstimationEngine {

    override suspend fun estimateDepth(bitmap: Bitmap): DepthEstimationResult {
        val (guideW, guideH) = DepthMapBuffer.computeBoundedDimensions(
            bitmap.width,
            bitmap.height,
            maxEdge = DepthMapBuffer.MAX_EDGE_PX,
        )
        val guideBitmap = if (bitmap.width == guideW && bitmap.height == guideH) {
            bitmap
        } else {
            bitmap.scale(guideW, guideH)
        }
        val pixels = IntArray(guideW * guideH)
        try {
            AndroidColorSpaceBridge.withNativePixelAccess(guideBitmap) {
                guideBitmap.getPixels(pixels, 0, guideW, 0, 0, guideW, guideH)
            }
            val maskResult = subjectMaskEngine.computeSubjectMask(guideBitmap)
            return buildDepthFromMask(
                pixels = pixels,
                width = guideW,
                height = guideH,
                subjectMask = maskResult.mask,
                accelerator = InferenceAccelerator.CPU_SALIENCY_FALLBACK,
                backendLabel = "Heuristic Depth (Offline)",
            )
        } finally {
            if (guideBitmap !== bitmap && !guideBitmap.isRecycled) {
                guideBitmap.recycle()
            }
        }
    }

    override fun estimateDepthFromPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): DepthEstimationResult {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return DepthEstimationResult(
                depthMap = DepthMapBuffer.createUniform(1, 1, 0.5f),
                accelerator = InferenceAccelerator.CPU_SALIENCY_FALLBACK,
                backendLabel = "Heuristic Depth (Offline)",
            )
        }
        val maskResult = subjectMaskEngine.computeSubjectMaskFromPixels(pixels, width, height)
        return buildDepthFromMask(
            pixels = pixels,
            width = width,
            height = height,
            subjectMask = maskResult.mask,
            accelerator = InferenceAccelerator.CPU_SALIENCY_FALLBACK,
            backendLabel = "Heuristic Depth (Offline)",
        )
    }

    override fun release() {
        // Delegates lifecycle to injected subjectMaskEngine owner.
    }

    private fun buildDepthFromMask(
        pixels: IntArray,
        width: Int,
        height: Int,
        subjectMask: com.craftexpress.app.editing.masking.SoftMaskBuffer,
        accelerator: InferenceAccelerator,
        backendLabel: String,
    ): DepthEstimationResult {
        val total = width * height
        val raw = FloatArray(total)
        val maxX = (width - 1).coerceAtLeast(1).toFloat()
        val maxY = (height - 1).coerceAtLeast(1).toFloat()

        var minVal = Float.POSITIVE_INFINITY
        var maxVal = Float.NEGATIVE_INFINITY
        for (y in 0 until height) {
            val ny = y / maxY
            val rowOff = y * width
            for (x in 0 until width) {
                val fg = subjectMask.sampleBilinear(x / maxX, ny)
                val v = (fg * 0.72f + ny * 0.28f).coerceIn(0f, 1f)
                val idx = rowOff + x
                raw[idx] = v
                if (v < minVal) minVal = v
                if (v > maxVal) maxVal = v
            }
        }

        val span = (maxVal - minVal).coerceAtLeast(1e-4f)
        for (i in 0 until total) {
            raw[i] = ((raw[i] - minVal) / span).coerceIn(0f, 1f)
        }

        val coarse = DepthMapBuffer(width, height, raw)
        val refined = coarse.refineWithGuide(pixels, width, height)
        return DepthEstimationResult(
            depthMap = refined,
            accelerator = accelerator,
            backendLabel = backendLabel,
        )
    }
}

/**
 * Strictly offline LiteRT monocular depth estimation engine backed by MIT-licensed MiDaS v2.1 small
 * (`assets/models/midas_v2_1_small_256.tflite`) with automatic hardware fallback and
 * [HeuristicDepthEstimationEngine] safety net for 4 GB RAM devices.
 */
class LiteRtDepthEstimationEngine(
    context: Context,
    subjectMaskEngine: SubjectMaskEngine = SaliencySubjectMaskEngine(),
    private val modelAssetPath: String = DEFAULT_MODEL_ASSET_PATH,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DepthEstimationEngine {

    private val appContext = context.applicationContext
    private val heuristicFallback = HeuristicDepthEstimationEngine(subjectMaskEngine)
    private val sessionMutex = Mutex()

    private var interpreter: Interpreter? = null
    private var nnApiDelegate: AutoCloseable? = null
    private var gpuDelegate: AutoCloseable? = null
    private var activeAccelerator: InferenceAccelerator? = null
    private val disabledTiers = HashSet<InferenceAccelerator>()

    val isInitialized: Boolean
        get() = interpreter != null

    override suspend fun estimateDepth(bitmap: Bitmap): DepthEstimationResult =
        withContext(computeDispatcher) {
            val (guideW, guideH) = DepthMapBuffer.computeBoundedDimensions(
                bitmap.width,
                bitmap.height,
                maxEdge = DepthMapBuffer.MAX_EDGE_PX,
            )
            val guideBitmap = if (bitmap.width == guideW && bitmap.height == guideH) {
                bitmap
            } else {
                bitmap.scale(guideW, guideH)
            }
            val guidePixels = IntArray(guideW * guideH)
            try {
                AndroidColorSpaceBridge.withNativePixelAccess(guideBitmap) {
                    guideBitmap.getPixels(guidePixels, 0, guideW, 0, 0, guideW, guideH)
                }
                runWithFallbackChain(guideBitmap, guidePixels, guideW, guideH)
            } finally {
                if (guideBitmap !== bitmap && !guideBitmap.isRecycled) {
                    guideBitmap.recycle()
                }
            }
        }

    override fun estimateDepthFromPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): DepthEstimationResult = heuristicFallback.estimateDepthFromPixels(pixels, width, height)

    override fun release() {
        releaseInterpreterLocked()
        heuristicFallback.release()
    }

    private suspend fun runWithFallbackChain(
        guideBitmap: Bitmap,
        guidePixels: IntArray,
        guideW: Int,
        guideH: Int,
    ): DepthEstimationResult = sessionMutex.withLock {
        val mappedModel = loadModelBuffer()
            ?: return@withLock heuristicFallback.estimateDepth(guideBitmap)

        val tierOrder = listOf(
            InferenceAccelerator.CPU_XNNPACK,
            InferenceAccelerator.NPU_NNAPI,
            InferenceAccelerator.GPU,
        )

        while (true) {
            val currentAccel = activeAccelerator
            val candidate = if (currentAccel != null && currentAccel !in disabledTiers) {
                currentAccel
            } else {
                tierOrder.firstOrNull { it !in disabledTiers }
            } ?: break

            if (interpreter == null || activeAccelerator != candidate) {
                releaseInterpreterLocked()
                if (!tryInitTier(mappedModel, candidate)) {
                    disabledTiers.add(candidate)
                    continue
                }
            }

            val interp = interpreter
            if (interp == null) {
                disabledTiers.add(candidate)
                continue
            }

            try {
                val coarse = executeDepthInference(interp, guideBitmap)
                val refined = coarse.refineWithGuide(guidePixels, guideW, guideH)
                return@withLock DepthEstimationResult(
                    depthMap = refined,
                    accelerator = candidate,
                    backendLabel = "${candidate.label} (MiDaS Depth)",
                )
            } catch (t: Throwable) {
                Log.w(TAG, "LiteRT depth inference failed on $candidate, falling back: ${t.message}")
                disabledTiers.add(candidate)
                releaseInterpreterLocked()
            }
        }

        heuristicFallback.estimateDepth(guideBitmap)
    }

    private fun tryInitTier(
        modelBuffer: MappedByteBuffer,
        tier: InferenceAccelerator,
    ): Boolean {
        val options = Interpreter.Options()
        var createdNnApi: NnApiDelegate? = null
        var createdGpu: GpuDelegate? = null

        return try {
            when (tier) {
                InferenceAccelerator.NPU_NNAPI -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
                    val nnOpts = NnApiDelegate.Options().apply {
                        setUseNnapiCpu(false)
                    }
                    createdNnApi = NnApiDelegate(nnOpts)
                    options.addDelegate(createdNnApi)
                }
                InferenceAccelerator.GPU -> {
                    val compatList = CompatibilityList()
                    if (!compatList.isDelegateSupportedOnThisDevice) {
                        compatList.close()
                        return false
                    }
                    val gpuOpts = compatList.bestOptionsForThisDevice
                    compatList.close()
                    createdGpu = GpuDelegate(gpuOpts)
                    options.addDelegate(createdGpu)
                }
                InferenceAccelerator.CPU_XNNPACK -> {
                    val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                    options.setNumThreads(threads)
                    options.setUseXNNPACK(true)
                }
                InferenceAccelerator.CPU_SALIENCY_FALLBACK -> return false
            }

            modelBuffer.rewind()
            val createdInterp = Interpreter(modelBuffer, options)
            interpreter = createdInterp
            nnApiDelegate = createdNnApi
            gpuDelegate = createdGpu
            activeAccelerator = tier
            Log.i(TAG, "Initialized LiteRT DepthEstimationEngine on ${tier.label}")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to initialize depth ${tier.label}: ${t.message}")
            runCatching { createdNnApi?.close() }
            runCatching { createdGpu?.close() }
            false
        }
    }

    private fun executeDepthInference(
        interpreter: Interpreter,
        guideBitmap: Bitmap,
    ): DepthMapBuffer {
        val inTensor = interpreter.getInputTensor(0)
        val outTensor = interpreter.getOutputTensor(0)
        val inShape = inTensor.shape()
        val outShape = outTensor.shape()

        val inH = inShape.getOrNull(1)?.takeIf { it > 0 } ?: DEFAULT_MODEL_INPUT_SIZE
        val inW = inShape.getOrNull(2)?.takeIf { it > 0 } ?: DEFAULT_MODEL_INPUT_SIZE
        val outH = outShape.getOrNull(1)?.takeIf { it > 0 } ?: inH
        val outW = outShape.getOrNull(2)?.takeIf { it > 0 } ?: inW

        val resized = if (guideBitmap.width == inW && guideBitmap.height == inH) {
            guideBitmap
        } else {
            guideBitmap.scale(inW, inH)
        }
        val pixels = IntArray(inW * inH)
        try {
            AndroidColorSpaceBridge.withNativePixelAccess(resized) {
                resized.getPixels(pixels, 0, inW, 0, 0, inW, inH)
            }
        } finally {
            if (resized !== guideBitmap && !resized.isRecycled) {
                resized.recycle()
            }
        }

        val inType = inTensor.dataType()
        val inQuant = inTensor.quantizationParams()
        val inScale = inQuant.scale.takeIf { it > 0f } ?: (1f / 255f)
        val inZero = inQuant.zeroPoint
        val inv255 = 1f / 255f

        val inputBuffer = when (inType) {
            DataType.UINT8 -> {
                ByteBuffer.allocateDirect(inW * inH * 3).order(ByteOrder.nativeOrder()).apply {
                    for (argb in pixels) {
                        val r = ((argb ushr 16) and 0xFF) * inv255
                        val g = ((argb ushr 8) and 0xFF) * inv255
                        val b = (argb and 0xFF) * inv255
                        put((r / inScale + inZero).roundToInt().coerceIn(0, 255).toByte())
                        put((g / inScale + inZero).roundToInt().coerceIn(0, 255).toByte())
                        put((b / inScale + inZero).roundToInt().coerceIn(0, 255).toByte())
                    }
                    rewind()
                }
            }
            DataType.INT8 -> {
                ByteBuffer.allocateDirect(inW * inH * 3).order(ByteOrder.nativeOrder()).apply {
                    for (argb in pixels) {
                        val r = ((argb ushr 16) and 0xFF) * inv255
                        val g = ((argb ushr 8) and 0xFF) * inv255
                        val b = (argb and 0xFF) * inv255
                        put((r / inScale + inZero).roundToInt().coerceIn(-128, 127).toByte())
                        put((g / inScale + inZero).roundToInt().coerceIn(-128, 127).toByte())
                        put((b / inScale + inZero).roundToInt().coerceIn(-128, 127).toByte())
                    }
                    rewind()
                }
            }
            else -> {
                ByteBuffer.allocateDirect(inW * inH * 3 * Float.SIZE_BYTES)
                    .order(ByteOrder.nativeOrder())
                    .apply {
                        for (argb in pixels) {
                            putFloat(((argb ushr 16) and 0xFF) * inv255)
                            putFloat(((argb ushr 8) and 0xFF) * inv255)
                            putFloat((argb and 0xFF) * inv255)
                        }
                        rewind()
                    }
            }
        }

        val outType = outTensor.dataType()
        val outQuant = outTensor.quantizationParams()
        val outScale = outQuant.scale.takeIf { it > 0f } ?: 1f
        val outZero = outQuant.zeroPoint
        val totalOut = outW * outH

        val outputBuffer = when (outType) {
            DataType.UINT8, DataType.INT8 ->
                ByteBuffer.allocateDirect(totalOut).order(ByteOrder.nativeOrder())
            else ->
                ByteBuffer.allocateDirect(totalOut * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
        }

        interpreter.run(inputBuffer, outputBuffer)
        outputBuffer.rewind()

        val rawDepth = FloatArray(totalOut)
        var minD = Float.POSITIVE_INFINITY
        var maxD = Float.NEGATIVE_INFINITY
        when (outType) {
            DataType.UINT8 -> {
                for (i in 0 until totalOut) {
                    val u = outputBuffer.get().toInt() and 0xFF
                    val d = (u - outZero) * outScale
                    rawDepth[i] = d
                    if (d < minD) minD = d
                    if (d > maxD) maxD = d
                }
            }
            DataType.INT8 -> {
                for (i in 0 until totalOut) {
                    val s = outputBuffer.get().toInt()
                    val d = (s - outZero) * outScale
                    rawDepth[i] = d
                    if (d < minD) minD = d
                    if (d > maxD) maxD = d
                }
            }
            else -> {
                val fb = outputBuffer.asFloatBuffer()
                for (i in 0 until totalOut) {
                    val d = fb.get(i).let { if (it.isFinite()) it else 0f }
                    rawDepth[i] = d
                    if (d < minD) minD = d
                    if (d > maxD) maxD = d
                }
            }
        }

        val span = (maxD - minD).coerceAtLeast(1e-5f)
        for (i in 0 until totalOut) {
            rawDepth[i] = ((rawDepth[i] - minD) / span).coerceIn(0f, 1f)
        }
        return DepthMapBuffer(outW, outH, rawDepth)
    }

    private fun loadModelBuffer(): MappedByteBuffer? = runCatching {
        appContext.assets.openFd(modelAssetPath).use { afd ->
            FileInputStream(afd.fileDescriptor).use { fis ->
                fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.length)
            }
        }
    }.getOrNull()

    private fun releaseInterpreterLocked() {
        runCatching { interpreter?.close() }
        interpreter = null
        runCatching { nnApiDelegate?.close() }
        nnApiDelegate = null
        runCatching { gpuDelegate?.close() }
        gpuDelegate = null
        activeAccelerator = null
    }

    companion object {
        private const val TAG = "LiteRtDepthEngine"
        const val DEFAULT_MODEL_ASSET_PATH = "models/midas_v2_1_small_256.tflite"
        const val DEFAULT_MODEL_INPUT_SIZE = 256
    }
}
