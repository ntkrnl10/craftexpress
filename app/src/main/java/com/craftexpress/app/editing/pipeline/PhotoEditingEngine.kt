package com.craftexpress.app.editing.pipeline

import android.graphics.Bitmap
import android.graphics.RenderEffect
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.DynamicRangeType
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.depth.DepthMapBuffer
import com.craftexpress.app.editing.detail.DetailMath
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.model.EditAdjustments
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt

enum class RenderBackend {
    GPU_AGSL,
    CPU_FLOAT,
}

interface WorkingSourceHandle {
    val bitmap: Bitmap?
    val sourceWidth: Int
    val sourceHeight: Int
    val sourceColorSpace: SourceColorSpace get() = SourceColorSpace.UNKNOWN
    val workingColorSpace: WorkingColorSpace get() = WorkingColorSpace.SRGB
    val isRawDng: Boolean get() = false
    val dynamicRange: DynamicRangeType get() = DynamicRangeType.SDR_8BIT
    fun release()
}

sealed interface EditorSourceResult {
    data class Success(val source: WorkingSourceHandle) : EditorSourceResult
    data class Failure(
        val error: ImageProcessingError,
        val message: String? = null,
    ) : EditorSourceResult
}

interface RenderSession {
    suspend fun render(
        adjustments: EditAdjustments,
        subjectMask: SoftMaskBuffer? = null,
        detectedFaces: List<DetectedFace> = emptyList(),
        depthMap: DepthMapBuffer? = null,
        interactiveDraft: Boolean = false,
    ): Bitmap?

    fun trimIntermediateCaches() {}

    fun release()
}

interface EditingPipeline {
    fun preferredPreviewBackend(): RenderBackend

    suspend fun loadEditorSource(
        uriString: String,
        maxEdgePx: Int = PhotoEditingEngine.DEFAULT_PREVIEW_MAX_EDGE,
    ): EditorSourceResult

    fun createGpuPreviewEffect(
        adjustments: EditAdjustments,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        renderWidthPx: Int = 0,
        renderHeightPx: Int = 0,
    ): RenderEffect?

    fun createRenderSession(source: WorkingSourceHandle): RenderSession
}

private class AndroidWorkingSource(
    val workingImage: WorkingImage,
) : WorkingSourceHandle {
    override val bitmap: Bitmap
        get() = workingImage.bitmap

    override val sourceWidth: Int
        get() = workingImage.sourceWidth

    override val sourceHeight: Int
        get() = workingImage.sourceHeight

    override val sourceColorSpace: SourceColorSpace
        get() = workingImage.sourceColorSpace

    override val workingColorSpace: WorkingColorSpace
        get() = workingImage.workingColorSpace

    override val isRawDng: Boolean
        get() = workingImage.isRawDng

    override val dynamicRange: DynamicRangeType
        get() = workingImage.dynamicRange

    override fun release() {
        // Defer bitmap pixel reclamation to ART GC so any frame still queued on Compose/HWUI never crashes.
    }
}

class CpuRenderSession internal constructor(
    source: WorkingImage,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val bufferPool: PreviewBufferPool = PreviewBufferPool(),
    private val interactiveDraftMaxEdgePx: Int = PhotoEditingEngine.INTERACTIVE_DRAFT_MAX_EDGE,
) : RenderSession {
    private val width: Int = source.bitmap.width
    private val height: Int = source.bitmap.height
    private val workingColorSpace: WorkingColorSpace = source.workingColorSpace
    private val pixelCount: Int = width * height
    private val sourcePixels = bufferPool.borrowIntArray(pixelCount)
    private val outputPixels = bufferPool.borrowIntArray(pixelCount)

    private var fullBitmaps: PreviewBufferPool.DoubleBufferedBitmapPair? =
        bufferPool.acquireBitmapPair(width, height, workingColorSpace)
    private val isRendering = AtomicBoolean(false)
    private val pendingTrim = AtomicBoolean(false)
    @Volatile
    private var released = false

    private val fullEngine: StagedCpuRenderEngine

    // Lazily created <= interactiveDraftMaxEdgePx interactive draft resources for 60 FPS slider scrubbing
    private val canUseInteractiveDraft: Boolean = max(width, height) > interactiveDraftMaxEdgePx
    private var draftWidth: Int = 0
    private var draftHeight: Int = 0
    private var draftSourcePixels: IntArray? = null
    private var draftOutputPixels: IntArray? = null
    private var draftBitmaps: PreviewBufferPool.DoubleBufferedBitmapPair? = null
    private var draftEngine: StagedCpuRenderEngine? = null

    init {
        AndroidColorSpaceBridge.readNativeArgbPixels(source.bitmap, sourcePixels)
        fullEngine = StagedCpuRenderEngine(
            sourcePixels = sourcePixels,
            width = width,
            height = height,
            workingColorSpace = workingColorSpace,
            applyCropFrameToFinishing = true,
            computeDispatcher = computeDispatcher,
            bufferPool = bufferPool,
        )
    }

    override suspend fun render(
        adjustments: EditAdjustments,
        subjectMask: SoftMaskBuffer?,
        detectedFaces: List<DetectedFace>,
        depthMap: DepthMapBuffer?,
        interactiveDraft: Boolean,
    ): Bitmap {
        check(!released) { "CpuRenderSession has been released" }
        isRendering.set(true)
        try {
            if (interactiveDraft && canUseInteractiveDraft) {
                val activeDraftEngine = ensureDraftEngine()
                val outPixels = draftOutputPixels!!
                activeDraftEngine.render(
                    adjustments = adjustments,
                    destinationPixels = outPixels,
                    subjectMask = subjectMask,
                    detectedFaces = detectedFaces,
                    depthMap = depthMap,
                )
                val target = draftBitmaps!!.nextWriteTarget()
                AndroidColorSpaceBridge.writeNativeArgbPixels(target, outPixels)
                return target
            }

            fullEngine.render(
                adjustments = adjustments,
                destinationPixels = outputPixels,
                subjectMask = subjectMask,
                detectedFaces = detectedFaces,
                depthMap = depthMap,
            )
            val pair = fullBitmaps ?: bufferPool.acquireBitmapPair(width, height, workingColorSpace).also {
                fullBitmaps = it
            }
            val target = pair.nextWriteTarget()
            AndroidColorSpaceBridge.writeNativeArgbPixels(target, outputPixels)
            return target
        } finally {
            isRendering.set(false)
            if (pendingTrim.getAndSet(false) && !released) {
                evictIntermediateBuffersNow()
            }
        }
    }

    override fun trimIntermediateCaches() {
        if (released) return
        if (isRendering.get()) {
            pendingTrim.set(true)
        } else {
            evictIntermediateBuffersNow()
        }
    }

    private fun evictIntermediateBuffersNow() {
        fullEngine.evictIntermediateCaches()
        draftEngine?.release()
        draftEngine = null
        bufferPool.returnIntArray(draftSourcePixels)
        draftSourcePixels = null
        bufferPool.returnIntArray(draftOutputPixels)
        draftOutputPixels = null
        bufferPool.releaseBitmapPair(draftBitmaps)
        draftBitmaps = null
    }

    private fun ensureDraftEngine(): StagedCpuRenderEngine {
        draftEngine?.let { return it }
        val (dw, dh) = SoftMaskBuffer.computeBoundedDimensions(
            width,
            height,
            maxEdge = interactiveDraftMaxEdgePx,
        )
        val draftPixels = bufferPool.borrowIntArray(dw * dh)
        downsampleArgbBilinear(sourcePixels, width, height, dw, dh, draftPixels)
        draftWidth = dw
        draftHeight = dh
        draftSourcePixels = draftPixels
        draftOutputPixels = bufferPool.borrowIntArray(dw * dh)
        draftBitmaps = bufferPool.acquireBitmapPair(dw, dh, workingColorSpace)

        val fullLongEdge = max(width, height).toFloat().coerceAtLeast(1f)
        val draftLongEdge = max(dw, dh).toFloat().coerceAtLeast(1f)
        val draftScale = DetailMath.computeResolutionScale(width, height) * (draftLongEdge / fullLongEdge)

        return StagedCpuRenderEngine(
            sourcePixels = draftPixels,
            width = dw,
            height = dh,
            workingColorSpace = workingColorSpace,
            applyCropFrameToFinishing = true,
            resolutionScaleOverride = draftScale,
            computeDispatcher = computeDispatcher,
            bufferPool = bufferPool,
        ).also { draftEngine = it }
    }

    override fun release() {
        if (released) return
        released = true
        pendingTrim.set(false)
        fullEngine.release()
        draftEngine?.release()
        draftEngine = null
        bufferPool.returnIntArray(sourcePixels)
        bufferPool.returnIntArray(outputPixels)
        bufferPool.returnIntArray(draftSourcePixels)
        draftSourcePixels = null
        bufferPool.returnIntArray(draftOutputPixels)
        draftOutputPixels = null
        bufferPool.releaseBitmapPair(fullBitmaps)
        fullBitmaps = null
        bufferPool.releaseBitmapPair(draftBitmaps)
        draftBitmaps = null
    }
}

private fun downsampleArgbBilinear(
    src: IntArray,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
    dst: IntArray,
) {
    if (srcW == dstW && srcH == dstH) {
        System.arraycopy(src, 0, dst, 0, dstW * dstH)
        return
    }
    val scaleX = (srcW - 1).coerceAtLeast(0).toFloat() / (dstW - 1).coerceAtLeast(1).toFloat()
    val scaleY = (srcH - 1).coerceAtLeast(0).toFloat() / (dstH - 1).coerceAtLeast(1).toFloat()
    for (y in 0 until dstH) {
        val sy = (y * scaleY).coerceIn(0f, (srcH - 1).toFloat())
        val y0 = sy.toInt().coerceIn(0, srcH - 1)
        val y1 = (y0 + 1).coerceIn(0, srcH - 1)
        val ty = sy - y0
        val row0 = y0 * srcW
        val row1 = y1 * srcW
        val dstRow = y * dstW
        for (x in 0 until dstW) {
            val sx = (x * scaleX).coerceIn(0f, (srcW - 1).toFloat())
            val x0 = sx.toInt().coerceIn(0, srcW - 1)
            val x1 = (x0 + 1).coerceIn(0, srcW - 1)
            val tx = sx - x0

            val p00 = src[row0 + x0]
            val p10 = src[row0 + x1]
            val p01 = src[row1 + x0]
            val p11 = src[row1 + x1]

            val w00 = (1f - tx) * (1f - ty)
            val w10 = tx * (1f - ty)
            val w01 = (1f - tx) * ty
            val w11 = tx * ty

            val a = (((p00 ushr 24) and 0xFF) * w00 + ((p10 ushr 24) and 0xFF) * w10 +
                ((p01 ushr 24) and 0xFF) * w01 + ((p11 ushr 24) and 0xFF) * w11).roundToInt().coerceIn(0, 255)
            val r = (((p00 ushr 16) and 0xFF) * w00 + ((p10 ushr 16) and 0xFF) * w10 +
                ((p01 ushr 16) and 0xFF) * w01 + ((p11 ushr 16) and 0xFF) * w11).roundToInt().coerceIn(0, 255)
            val g = (((p00 ushr 8) and 0xFF) * w00 + ((p10 ushr 8) and 0xFF) * w10 +
                ((p01 ushr 8) and 0xFF) * w01 + ((p11 ushr 8) and 0xFF) * w11).roundToInt().coerceIn(0, 255)
            val b = ((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 +
                (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11).roundToInt().coerceIn(0, 255)

            dst[dstRow + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}

class PhotoEditingEngine(
    private val sourceDecoder: SourceImageDecoder,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    val previewBufferPool: PreviewBufferPool = PreviewBufferPool(),
    private val interactiveDraftMaxEdgePx: Int = INTERACTIVE_DRAFT_MAX_EDGE,
    private val hardwareAccelerationEnabledProvider: () -> Boolean = { true },
) : EditingPipeline {

    private val activeSessionsLock = Any()
    private val activeSessions = mutableListOf<WeakReference<CpuRenderSession>>()

    fun trimIntermediateCaches() {
        val liveSessions = synchronized(activeSessionsLock) {
            val iterator = activeSessions.iterator()
            val live = mutableListOf<CpuRenderSession>()
            while (iterator.hasNext()) {
                val ref = iterator.next().get()
                if (ref == null) {
                    iterator.remove()
                } else {
                    live.add(ref)
                }
            }
            live
        }
        liveSessions.forEach { it.trimIntermediateCaches() }
        previewBufferPool.trim()
    }

    override fun preferredPreviewBackend(): RenderBackend =
        if (hardwareAccelerationEnabledProvider() && AgslAdjustmentShader.isSupported()) {
            RenderBackend.GPU_AGSL
        } else {
            RenderBackend.CPU_FLOAT
        }

    suspend fun loadWorkingSource(
        uriString: String,
        maxEdgePx: Int = DEFAULT_PREVIEW_MAX_EDGE,
    ): ImageLoadResult = sourceDecoder.decodeWorkingImage(uriString, maxEdgePx)

    override suspend fun loadEditorSource(
        uriString: String,
        maxEdgePx: Int,
    ): EditorSourceResult {
        return when (val result = loadWorkingSource(uriString, maxEdgePx)) {
            is ImageLoadResult.Success -> EditorSourceResult.Success(AndroidWorkingSource(result.image))
            is ImageLoadResult.Failure -> EditorSourceResult.Failure(result.error, result.message)
        }
    }

    suspend fun renderBitmap(
        source: WorkingImage,
        adjustments: EditAdjustments,
        subjectMask: SoftMaskBuffer? = null,
        detectedFaces: List<DetectedFace> = emptyList(),
        depthMap: DepthMapBuffer? = null,
    ): Bitmap {
        val width = source.bitmap.width
        val height = source.bitmap.height
        val pixelCount = width * height
        val sourcePixels = previewBufferPool.borrowIntArray(pixelCount)
        val outputPixels = previewBufferPool.borrowIntArray(pixelCount)
        return try {
            AndroidColorSpaceBridge.readNativeArgbPixels(source.bitmap, sourcePixels)
            CpuPixelEditProcessor.processArgbBufferParallel(
                source = sourcePixels,
                destination = outputPixels,
                width = width,
                height = height,
                adjustments = adjustments,
                dispatcher = computeDispatcher,
                workingColorSpace = source.workingColorSpace,
                subjectMask = subjectMask,
                detectedFaces = detectedFaces,
                depthMap = depthMap,
            )

            val outputBitmap = AndroidColorSpaceBridge.createTaggedBitmap(
                width = width,
                height = height,
                workingColorSpace = source.workingColorSpace,
            )
            AndroidColorSpaceBridge.writeNativeArgbPixels(outputBitmap, outputPixels)
            outputBitmap
        } finally {
            previewBufferPool.returnIntArray(sourcePixels)
            previewBufferPool.returnIntArray(outputPixels)
        }
    }

    override fun createGpuPreviewEffect(
        adjustments: EditAdjustments,
        workingColorSpace: WorkingColorSpace,
        renderWidthPx: Int,
        renderHeightPx: Int,
    ): RenderEffect? {
        if (!hardwareAccelerationEnabledProvider() ||
            !adjustments.hasTonalOrColorChanges ||
            adjustments.hasVisionChanges ||
            adjustments.hasLensBlurChanges ||
            !AgslAdjustmentShader.isSupported()
        ) {
            return null
        }
        return runCatching {
            AgslAdjustmentShader.createRenderEffect(
                adjustments = adjustments,
                workingColorSpace = workingColorSpace,
                renderWidthPx = renderWidthPx,
                renderHeightPx = renderHeightPx,
            )
        }.getOrNull()
    }

    override fun createRenderSession(source: WorkingSourceHandle): RenderSession {
        val androidSource = source as? AndroidWorkingSource
            ?: throw IllegalArgumentException("Unsupported WorkingSourceHandle implementation")
        return CpuRenderSession(
            source = androidSource.workingImage,
            computeDispatcher = computeDispatcher,
            bufferPool = previewBufferPool,
            interactiveDraftMaxEdgePx = interactiveDraftMaxEdgePx,
        ).also { session ->
            synchronized(activeSessionsLock) {
                activeSessions.removeAll { it.get() == null }
                activeSessions.add(WeakReference(session))
            }
        }
    }

    companion object {
        const val DEFAULT_PREVIEW_MAX_EDGE = SourceImageDecoder.DEFAULT_MAX_EDGE_PX
        const val INTERACTIVE_DRAFT_MAX_EDGE = 800
    }
}
