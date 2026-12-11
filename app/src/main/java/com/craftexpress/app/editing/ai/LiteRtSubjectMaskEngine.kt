package com.craftexpress.app.editing.ai

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.core.graphics.scale
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.masking.MaskEdgeRefiner
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.nnapi.NnApiDelegate

/**
 * Strictly offline LiteRT on-device segmentation runtime targeting bundled Apache-2.0 DeepLabv3
 * (`assets/models/deeplab_v3.tflite`) with an automatic hardware fallback chain:
 *
 * `NNAPI / NPU -> GPU Delegate -> CPU (XNNPACK, 2-4 threads) -> Pure-Kotlin Saliency`
 */
class LiteRtSubjectMaskEngine(
    context: Context,
    private val modelAssetPath: String = DEFAULT_MODEL_ASSET_PATH,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SubjectMaskEngine {

    private val appContext: Context = context.applicationContext
    private val saliencyFallback = SaliencySubjectMaskEngine()
    private val sessionMutex = Mutex()

    private var interpreter: Interpreter? = null
    private var nnApiDelegate: AutoCloseable? = null
    private var gpuDelegate: AutoCloseable? = null
    private var activeAccelerator: InferenceAccelerator? = null
    private var disabledTiers = HashSet<InferenceAccelerator>()

    val isInitialized: Boolean
        get() = interpreter != null

    override suspend fun computeSubjectMask(bitmap: Bitmap): SubjectMaskResult =
        withContext(computeDispatcher) {
            val (guideW, guideH) = SoftMaskBuffer.computeBoundedDimensions(
                bitmap.width,
                bitmap.height,
                maxEdge = SoftMaskBuffer.MAX_EDGE_PX,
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

    override fun computeSubjectMaskFromPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): SubjectMaskResult = saliencyFallback.computeSubjectMaskFromPixels(pixels, width, height)

    override fun release() {
        releaseInterpreterLocked()
        saliencyFallback.release()
    }

    private suspend fun runWithFallbackChain(
        guideBitmap: Bitmap,
        guidePixels: IntArray,
        guideW: Int,
        guideH: Int,
    ): SubjectMaskResult = sessionMutex.withLock {
        val tierOrder = listOf(
            InferenceAccelerator.NPU_NNAPI,
            InferenceAccelerator.GPU,
            InferenceAccelerator.CPU_XNNPACK,
        )

        val mappedModel = loadModelBuffer()
        if (mappedModel == null) {
            return@withLock saliencyFallback.computeSubjectMaskFromPixels(guidePixels, guideW, guideH)
        }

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
                val coarse = executeSegmentation(interp, guideBitmap)
                val vocCoverage = coarse.coverage()
                val effectiveCoarse = if (vocCoverage in MIN_USEFUL_VOC_COVERAGE..MAX_USEFUL_VOC_COVERAGE) {
                    coarse
                } else {
                    // For scenes outside the 20 PASCAL VOC classes, fall back smoothly to saliency.
                    val sal = saliencyFallback.computeSubjectMaskFromPixels(guidePixels, guideW, guideH)
                    return@withLock sal.copy(accelerator = candidate)
                }

                val refined = MaskEdgeRefiner.refine(
                    coarseMask = effectiveCoarse,
                    guideArgb = guidePixels,
                    guideWidth = guideW,
                    guideHeight = guideH,
                    feather = MaskingAdjustments.DEFAULT_FEATHER,
                )
                return@withLock SubjectMaskResult(
                    mask = refined,
                    accelerator = candidate,
                    subjectCoverage = refined.coverage(),
                )
            } catch (t: Throwable) {
                Log.w(TAG, "LiteRT inference failed on $candidate, falling back: ${t.message}")
                disabledTiers.add(candidate)
                releaseInterpreterLocked()
            }
        }

        saliencyFallback.computeSubjectMaskFromPixels(guidePixels, guideW, guideH)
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
            Log.i(TAG, "Initialized LiteRT SubjectMaskEngine on ${tier.label}")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to initialize ${tier.label}: ${t.message}")
            runCatching { createdNnApi?.close() }
            runCatching { createdGpu?.close() }
            false
        }
    }

    private fun executeSegmentation(
        interpreter: Interpreter,
        guideBitmap: Bitmap,
    ): SoftMaskBuffer {
        val inShape = interpreter.getInputTensor(0).shape()
        val outShape = interpreter.getOutputTensor(0).shape()
        val inH = inShape.getOrNull(1)?.takeIf { it > 0 } ?: DEFAULT_MODEL_INPUT_SIZE
        val inW = inShape.getOrNull(2)?.takeIf { it > 0 } ?: DEFAULT_MODEL_INPUT_SIZE
        val outH = outShape.getOrNull(1)?.takeIf { it > 0 } ?: inH
        val outW = outShape.getOrNull(2)?.takeIf { it > 0 } ?: inW
        val numClasses = outShape.getOrNull(3)?.takeIf { it > 1 } ?: DEFAULT_VOC_CLASSES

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

        val inputBuffer = ByteBuffer
            .allocateDirect(inW * inH * 3 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
        val invHalf = 1f / 127.5f
        for (argb in pixels) {
            val r = ((argb ushr 16) and 0xFF) * invHalf - 1f
            val g = ((argb ushr 8) and 0xFF) * invHalf - 1f
            val b = (argb and 0xFF) * invHalf - 1f
            inputBuffer.putFloat(r)
            inputBuffer.putFloat(g)
            inputBuffer.putFloat(b)
        }
        inputBuffer.rewind()

        val outputBuffer = ByteBuffer
            .allocateDirect(outW * outH * numClasses * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
        interpreter.run(inputBuffer, outputBuffer)
        outputBuffer.rewind()

        val outFloat = outputBuffer.asFloatBuffer()
        val maskBytes = ByteArray(outW * outH)
        val logits = FloatArray(numClasses)
        val total = outW * outH
        for (i in 0 until total) {
            outFloat.get(logits)
            var maxLogit = logits[0]
            for (c in 1 until numClasses) {
                if (logits[c] > maxLogit) maxLogit = logits[c]
            }
            var sumExp = 0f
            for (c in 0 until numClasses) {
                sumExp += exp(logits[c] - maxLogit)
            }
            val bgProb = if (sumExp > 1e-6f) exp(logits[0] - maxLogit) / sumExp else 1f
            val fgProb = (1f - bgProb).coerceIn(0f, 1f)
            maskBytes[i] = (fgProb * 255f).roundToInt().coerceIn(0, 255).toByte()
        }
        return SoftMaskBuffer(outW, outH, maskBytes)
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
        private const val TAG = "LiteRtSubjectMask"
        const val DEFAULT_MODEL_ASSET_PATH = "models/deeplab_v3.tflite"
        const val DEFAULT_MODEL_INPUT_SIZE = 257
        const val DEFAULT_VOC_CLASSES = 21
        private const val MIN_USEFUL_VOC_COVERAGE = 0.02f
        private const val MAX_USEFUL_VOC_COVERAGE = 0.96f
    }
}
