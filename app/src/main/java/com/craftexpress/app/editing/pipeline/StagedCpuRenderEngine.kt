package com.craftexpress.app.editing.pipeline

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.depth.DepthMapBuffer
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import com.craftexpress.app.editing.depth.OpticalDepthBlurProcessor
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.detail.DetailMath
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.effects.EffectsMath
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.face.FaceReshapeProcessor
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.masking.MaskingProcessor
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.optics.OpticsMath
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.retouch.RetouchProcessor
import com.craftexpress.app.editing.vision.HarmonixVisionProcessor
import com.craftexpress.app.editing.vision.ReferenceColorStats
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin dirty-flag stage cache engine backing [CpuRenderSession].
 *
 * Logical stage boundaries:
 * - **Stage A (Structural Base):** Retouch + Face Reshape + Optics -> cached `IntArray`
 * - **Stage B Mask (Local Mask Layer):** Subject/Object Masking -> cached `IntArray`
 * - **Stage B Spatial (Depth & Local Spatial):** Point + NR + Sharpen + Dehaze + Clarity + Texture + Glow + Lens Blur -> cached `FloatArray`
 * - **Stage C (Tone/Color & Finishing):** Harmonix™ VISION (Halation/RefMatch/AgX/Look) + Grain/Vignette + Quantize
 *   (or Point + Quantize directly from Stage B Mask when no spatial/finishing/Vision ops are active).
 *
 * Outputs match uncached [CpuPixelEditProcessor.processArgbBufferParallel] bit-for-bit.
 */
class StagedCpuRenderEngine(
    private val sourcePixels: IntArray,
    private val width: Int,
    private val height: Int,
    private val workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
    private val applyCropFrameToFinishing: Boolean = true,
    private val resolutionScaleOverride: Float? = null,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val bufferPool: PreviewBufferPool? = null,
) {
    init {
        require(width > 0 && height > 0) { "Dimensions must be positive ($width x $height)" }
        require(sourcePixels.size >= width * height) {
            "sourcePixels too small (${sourcePixels.size}) for $width x $height"
        }
    }

    data class ExecutionStats(
        val stageACount: Int = 0,
        val stageBMaskCount: Int = 0,
        val stageBSpatialCount: Int = 0,
        val stageCCount: Int = 0,
    )

    private val totalPixels: Int = width * height
    private val resolutionScale: Float = resolutionScaleOverride ?: DetailMath.computeResolutionScale(width, height)
    private var released = false

    private var stageAKey: StageAKey? = null
    private var stageABuf: IntArray? = null
    private var stageAOut: IntArray = sourcePixels

    private var stageBMaskKey: StageBMaskKey? = null
    private var stageBMaskBuf: IntArray? = null
    private var stageBMaskOut: IntArray = sourcePixels

    private var stageBSpatialKey: StageBSpatialKey? = null
    private var stageBFloatBuf: FloatArray? = null
    private var scratchFloatBuf: FloatArray? = null
    private var cachedVisionSourceStats: ReferenceColorStats? = null
    private var halationRowScratch: FloatArray? = null
    private var halationHorizScratch: FloatArray? = null

    var stats: ExecutionStats = ExecutionStats()
        private set

    suspend fun render(
        adjustments: EditAdjustments,
        destinationPixels: IntArray,
        subjectMask: SoftMaskBuffer? = null,
        detectedFaces: List<DetectedFace> = emptyList(),
        depthMap: DepthMapBuffer? = null,
        quantizationMode: OutputQuantizer.QuantizationMode = OutputQuantizer.DEFAULT_MODE,
    ) {
        check(!released) { "StagedCpuRenderEngine has been released" }
        require(destinationPixels.size >= totalPixels) {
            "destinationPixels too small (${destinationPixels.size}) for $width x $height"
        }

        val compiled = AdjustmentMath.compile(adjustments, workingColorSpace)
        val selectedFace = if (compiled.hasFaceReshape && detectedFaces.isNotEmpty()) {
            detectedFaces.getOrNull(compiled.faceReshape.faceIndex) ?: detectedFaces.firstOrNull()
        } else {
            null
        }
        val applyFaceReshape = compiled.hasFaceReshape && selectedFace != null
        val applyMasking = compiled.hasMasking && subjectMask != null
        val applyLensBlur = compiled.hasLensBlur && depthMap != null

        val isNoOp = compiled.isIdentity || (
            !compiled.hasRetouch &&
                !applyFaceReshape &&
                !compiled.hasOptics &&
                !applyMasking &&
                !compiled.hasPointChanges &&
                !compiled.hasSpatialChanges &&
                !compiled.hasFinishingEffects &&
                !compiled.hasVision &&
                !applyLensBlur
            )
        if (isNoOp) {
            System.arraycopy(sourcePixels, 0, destinationPixels, 0, totalPixels)
            return
        }
        coroutineContext.ensureActive()

        // Fast exact direct exits when only Stage A or Masking is active (avoids extra copy when destination is final)
        if (compiled.hasRetouch &&
            !applyFaceReshape && !compiled.hasOptics && !applyMasking &&
            !compiled.hasPointChanges && !compiled.hasSpatialChanges &&
            !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur
        ) {
            val stageA = ensureStageA(compiled, selectedFace, applyFaceReshape)
            System.arraycopy(stageA, 0, destinationPixels, 0, totalPixels)
            return
        }

        val nextStageAKey = StageAKey(
            retouch = if (compiled.hasRetouch) compiled.retouch else RetouchAdjustments.Default,
            faceReshape = if (applyFaceReshape) compiled.faceReshape else FaceReshapeAdjustments.Default,
            selectedFace = if (applyFaceReshape) selectedFace else null,
            optics = if (compiled.hasOptics) compiled.optics else OpticsAdjustments.Default,
            workingColorSpace = compiled.workingColorSpace,
        )
        val stageAOutput = if (stageAKey == nextStageAKey) {
            stageAOut
        } else {
            val out = computeStageA(compiled, selectedFace, applyFaceReshape)
            stageAKey = nextStageAKey
            stageAOut = out
            stageBMaskKey = null
            stageBSpatialKey = null
            out
        }
        coroutineContext.ensureActive()

        val nextMaskKey = StageBMaskKey(
            stageAKey = nextStageAKey,
            masking = if (applyMasking) compiled.masking else MaskingAdjustments.Default,
            subjectMaskRef = if (applyMasking) IdentityRef(subjectMask) else null,
            workingColorSpace = compiled.workingColorSpace,
        )
        val stageBMaskOutput = if (stageBMaskKey == nextMaskKey) {
            stageBMaskOut
        } else {
            val out = computeStageBMask(stageAOutput, compiled, subjectMask, applyMasking)
            stageBMaskKey = nextMaskKey
            stageBMaskOut = out
            stageBSpatialKey = null
            out
        }
        coroutineContext.ensureActive()

        // Non-spatial Stage C fast path (Point tone/color only directly from Stage B Mask)
        if (!compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
            if (!compiled.hasPointChanges) {
                System.arraycopy(stageBMaskOutput, 0, destinationPixels, 0, totalPixels)
            } else {
                stats = stats.copy(stageCCount = stats.stageCCount + 1)
                CpuPixelEditProcessor.processCompiledRange(
                    source = stageBMaskOutput,
                    destination = destinationPixels,
                    count = totalPixels,
                    compiled = compiled,
                    dispatcher = computeDispatcher,
                    pixelOffset = 0,
                    quantizationMode = quantizationMode,
                )
            }
            return
        }

        // Stage B Spatial -> Stage C (Harmonix™ VISION + Finishing + Quantize)
        val validatedSourceAdjustments = adjustments.validated()
        val nextSpatialKey = StageBSpatialKey(
            stageBMaskKey = nextMaskKey,
            pointFingerprint = PointAdjustmentsFingerprint.from(validatedSourceAdjustments),
            detail = if (compiled.hasSpatialChanges) compiled.detail else DetailAdjustments.Default,
            presenceFingerprint = EffectsPresenceFingerprint.from(compiled.effects),
            lensBlur = if (applyLensBlur) compiled.lensBlur else LensBlurAdjustments.Default,
            depthMapRef = if (applyLensBlur) IdentityRef(depthMap) else null,
            workingColorSpace = compiled.workingColorSpace,
            resolutionScale = resolutionScale,
            needsVisionSourceStats = compiled.vision.hasReferenceMatch,
        )

        val neededFloats = totalPixels * 3
        val stageBFloat: FloatArray
        val sourceStats: ReferenceColorStats?
        if (stageBSpatialKey == nextSpatialKey && stageBFloatBuf != null) {
            stageBFloat = stageBFloatBuf!!
            sourceStats = cachedVisionSourceStats
        } else {
            sourceStats = if (compiled.vision.hasReferenceMatch) {
                CpuPixelEditProcessor.computeVisionSourceStats(stageBMaskOutput, totalPixels, compiled)
            } else {
                null
            }
            stageBFloat = computeStageBSpatial(
                sourceArgb = stageBMaskOutput,
                compiled = compiled,
                depthMap = if (applyLensBlur) depthMap else null,
                neededFloats = neededFloats,
            )
            stageBSpatialKey = nextSpatialKey
            cachedVisionSourceStats = sourceStats
        }

        stats = stats.copy(stageCCount = stats.stageCCount + 1)
        coroutineContext.ensureActive()
        runStageC(
            stageBMaskOutput = stageBMaskOutput,
            stageBFloat = stageBFloat,
            destinationPixels = destinationPixels,
            compiled = compiled,
            visionSourceStats = sourceStats,
            neededFloats = neededFloats,
            quantizationMode = quantizationMode,
        )
    }

    fun evictIntermediateCaches() {
        if (released) return
        stageAKey = null
        stageBMaskKey = null
        stageBSpatialKey = null
        cachedVisionSourceStats = null
        stageAOut = sourcePixels
        stageBMaskOut = sourcePixels
        bufferPool?.let { pool ->
            pool.returnIntArray(stageABuf)
            pool.returnIntArray(stageBMaskBuf)
            pool.returnFloatArray(stageBFloatBuf)
            pool.returnFloatArray(scratchFloatBuf)
            pool.returnFloatArray(halationRowScratch)
            pool.returnFloatArray(halationHorizScratch)
        }
        stageABuf = null
        stageBMaskBuf = null
        stageBFloatBuf = null
        scratchFloatBuf = null
        halationRowScratch = null
        halationHorizScratch = null
    }

    fun release() {
        if (released) return
        evictIntermediateCaches()
        released = true
        stageAOut = IntArray(0)
        stageBMaskOut = IntArray(0)
    }

    private fun ensureStageA(
        compiled: AdjustmentMath.CompiledAdjustments,
        selectedFace: DetectedFace?,
        applyFaceReshape: Boolean,
    ): IntArray {
        val nextKey = StageAKey(
            retouch = if (compiled.hasRetouch) compiled.retouch else RetouchAdjustments.Default,
            faceReshape = if (applyFaceReshape) compiled.faceReshape else FaceReshapeAdjustments.Default,
            selectedFace = if (applyFaceReshape) selectedFace else null,
            optics = if (compiled.hasOptics) compiled.optics else OpticsAdjustments.Default,
            workingColorSpace = compiled.workingColorSpace,
        )
        if (stageAKey == nextKey) return stageAOut
        val out = computeStageA(compiled, selectedFace, applyFaceReshape)
        stageAKey = nextKey
        stageAOut = out
        stageBMaskKey = null
        stageBSpatialKey = null
        return out
    }

    private fun computeStageA(
        compiled: AdjustmentMath.CompiledAdjustments,
        selectedFace: DetectedFace?,
        applyFaceReshape: Boolean,
    ): IntArray {
        if (!compiled.hasRetouch && !applyFaceReshape && !compiled.hasOptics) {
            return sourcePixels
        }
        stats = stats.copy(stageACount = stats.stageACount + 1)

        var currentSrc = sourcePixels
        val workA = stageABuf ?: (bufferPool?.borrowIntArray(totalPixels) ?: IntArray(totalPixels)).also { stageABuf = it }
        var usedWorkA = false

        if (compiled.hasRetouch) {
            System.arraycopy(currentSrc, 0, workA, 0, totalPixels)
            RetouchProcessor.applyToArgbPixels(workA, width, height, compiled.retouch)
            currentSrc = workA
            usedWorkA = true
        }
        if (applyFaceReshape && selectedFace != null) {
            val dest = if (usedWorkA) {
                stageBMaskBuf ?: (bufferPool?.borrowIntArray(totalPixels) ?: IntArray(totalPixels)).also { stageBMaskBuf = it }
            } else {
                workA
            }
            FaceReshapeProcessor.applyToArgbPixels(
                source = currentSrc,
                destination = dest,
                width = width,
                height = height,
                faceReshape = compiled.faceReshape,
                face = selectedFace,
            )
            if (dest !== workA) {
                System.arraycopy(dest, 0, workA, 0, totalPixels)
            }
            currentSrc = workA
            usedWorkA = true
        }
        if (compiled.hasOptics) {
            val dest = if (usedWorkA) {
                stageBMaskBuf ?: (bufferPool?.borrowIntArray(totalPixels) ?: IntArray(totalPixels)).also { stageBMaskBuf = it }
            } else {
                workA
            }
            OpticsMath.applyOpticsToArgbBuffer(
                source = currentSrc,
                destination = dest,
                width = width,
                height = height,
                optics = compiled.optics,
                workingColorSpace = compiled.workingColorSpace,
            )
            if (dest !== workA) {
                System.arraycopy(dest, 0, workA, 0, totalPixels)
            }
        }
        return workA
    }

    private fun computeStageBMask(
        stageAOutput: IntArray,
        compiled: AdjustmentMath.CompiledAdjustments,
        subjectMask: SoftMaskBuffer?,
        applyMasking: Boolean,
    ): IntArray {
        if (!applyMasking || subjectMask == null) {
            return stageAOutput
        }
        stats = stats.copy(stageBMaskCount = stats.stageBMaskCount + 1)
        val dst = stageBMaskBuf ?: (bufferPool?.borrowIntArray(totalPixels) ?: IntArray(totalPixels)).also { stageBMaskBuf = it }
        MaskingProcessor.applyToArgbPixels(
            source = stageAOutput,
            destination = dst,
            width = width,
            height = height,
            masking = compiled.masking,
            subjectMask = subjectMask,
            workingColorSpace = compiled.workingColorSpace,
        )
        return dst
    }

    private suspend fun computeStageBSpatial(
        sourceArgb: IntArray,
        compiled: AdjustmentMath.CompiledAdjustments,
        depthMap: DepthMapBuffer?,
        neededFloats: Int,
    ): FloatArray {
        stats = stats.copy(stageBSpatialCount = stats.stageBSpatialCount + 1)
        val detail = compiled.detail
        val effects = compiled.effects
        val applyLensBlur = compiled.hasLensBlur && depthMap != null

        val hSharp = DetailMath.computeSharpenHaloRows(detail, resolutionScale)
        val hDehaze = EffectsMath.computeDehazeHaloRows(effects, resolutionScale)
        val hClarity = EffectsMath.computeClarityHaloRows(effects, resolutionScale)
        val hTexture = EffectsMath.computeTextureHaloRows(effects, resolutionScale)
        val hGlow = EffectsMath.computeGlowHaloRows(effects, resolutionScale)
        val hLensBlur = if (applyLensBlur) OpticalDepthBlurProcessor.computeHaloRows(compiled.lensBlur, resolutionScale) else 0
        val hVision = HarmonixVisionProcessor.computeHaloRows(compiled.vision, resolutionScale)

        val bufA = stageBFloatBuf ?: (bufferPool?.borrowFloatArray(neededFloats) ?: FloatArray(neededFloats)).also { stageBFloatBuf = it }
        fun getScratch(): FloatArray = scratchFloatBuf ?: (bufferPool?.borrowFloatArray(neededFloats) ?: FloatArray(neededFloats)).also { scratchFloatBuf = it }
        fun spareFor(current: FloatArray): FloatArray = if (current !== bufA) bufA else getScratch()

        CpuPixelEditProcessor.runRowParallel(0, height, computeDispatcher) { rowStart, rowEnd ->
            CpuPixelEditProcessor.pointProcessToFloatRgb(sourceArgb, bufA, width, rowStart, rowEnd, compiled)
        }
        var current = bufA

        if (detail.hasNoiseReduction) {
            val downstreamHalo = hSharp + hDehaze + hClarity + hTexture + hGlow + hLensBlur + hVision
            val s = max(0, -downstreamHalo)
            val e = min(height, height + downstreamHalo)
            val dst = spareFor(current)
            CpuPixelEditProcessor.runRowParallel(s, e, computeDispatcher) { rs, re ->
                DetailMath.applyNoiseReductionRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    height = height,
                    startRow = rs,
                    endRowExclusive = re,
                    detail = detail,
                    workingColorSpace = compiled.workingColorSpace,
                    resolutionScale = resolutionScale,
                )
            }
            current = dst
        }

        if (detail.hasSharpening) {
            val downstreamHalo = hDehaze + hClarity + hTexture + hGlow + hLensBlur + hVision
            val s = max(0, -downstreamHalo)
            val e = min(height, height + downstreamHalo)
            val dst = spareFor(current)
            CpuPixelEditProcessor.runRowParallel(s, e, computeDispatcher) { rs, re ->
                DetailMath.applySharpeningRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    height = height,
                    startRow = rs,
                    endRowExclusive = re,
                    detail = detail,
                    workingColorSpace = compiled.workingColorSpace,
                    resolutionScale = resolutionScale,
                )
            }
            current = dst
        }

        if (effects.hasDehaze) {
            val downstreamHalo = hClarity + hTexture + hGlow + hLensBlur + hVision
            val s = max(0, -downstreamHalo)
            val e = min(height, height + downstreamHalo)
            val dst = spareFor(current)
            CpuPixelEditProcessor.runRowParallel(s, e, computeDispatcher) { rs, re ->
                EffectsMath.applyDehazeRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    height = height,
                    startRow = rs,
                    endRowExclusive = re,
                    effects = effects,
                    workingColorSpace = compiled.workingColorSpace,
                    resolutionScale = resolutionScale,
                )
            }
            current = dst
        }

        if (effects.hasClarity) {
            val downstreamHalo = hTexture + hGlow + hLensBlur + hVision
            val s = max(0, -downstreamHalo)
            val e = min(height, height + downstreamHalo)
            val dst = spareFor(current)
            CpuPixelEditProcessor.runRowParallel(s, e, computeDispatcher) { rs, re ->
                EffectsMath.applyClarityRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    height = height,
                    startRow = rs,
                    endRowExclusive = re,
                    effects = effects,
                    workingColorSpace = compiled.workingColorSpace,
                    resolutionScale = resolutionScale,
                )
            }
            current = dst
        }

        if (effects.hasTexture) {
            val downstreamHalo = hGlow + hLensBlur + hVision
            val s = max(0, -downstreamHalo)
            val e = min(height, height + downstreamHalo)
            val dst = spareFor(current)
            CpuPixelEditProcessor.runRowParallel(s, e, computeDispatcher) { rs, re ->
                EffectsMath.applyTextureRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    height = height,
                    startRow = rs,
                    endRowExclusive = re,
                    effects = effects,
                    workingColorSpace = compiled.workingColorSpace,
                    resolutionScale = resolutionScale,
                )
            }
            current = dst
        }

        if (effects.hasGlow) {
            val downstreamHalo = hLensBlur + hVision
            val s = max(0, -downstreamHalo)
            val e = min(height, height + downstreamHalo)
            val dst = spareFor(current)
            CpuPixelEditProcessor.runRowParallel(s, e, computeDispatcher) { rs, re ->
                EffectsMath.applyGlowRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    height = height,
                    startRow = rs,
                    endRowExclusive = re,
                    effects = effects,
                    workingColorSpace = compiled.workingColorSpace,
                    resolutionScale = resolutionScale,
                )
            }
            current = dst
        }

        if (applyLensBlur && depthMap != null) {
            val dst = spareFor(current)
            CpuPixelEditProcessor.runRowParallel(0, height, computeDispatcher) { rs, re ->
                OpticalDepthBlurProcessor.applyLensBlurRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    readRows = height,
                    startRow = rs,
                    endRowExclusive = re,
                    interiorStartRow = 0,
                    globalStartRow = 0,
                    fullImageHeight = height,
                    lensBlur = compiled.lensBlur,
                    depthMap = depthMap,
                    workingColorSpace = compiled.workingColorSpace,
                    resolutionScale = resolutionScale,
                    bufferPool = bufferPool,
                )
            }
            current = dst
        }

        if (current !== bufA) {
            // Swap references so stageBFloatBuf holds the finished Stage B output cleanly
            stageBFloatBuf = current
            scratchFloatBuf = bufA
        }
        return current
    }

    private suspend fun runStageC(
        stageBMaskOutput: IntArray,
        stageBFloat: FloatArray,
        destinationPixels: IntArray,
        compiled: AdjustmentMath.CompiledAdjustments,
        visionSourceStats: ReferenceColorStats?,
        neededFloats: Int,
        quantizationMode: OutputQuantizer.QuantizationMode,
    ) {
        var finalRgb = stageBFloat
        if (compiled.hasVision) {
            val dst = scratchFloatBuf ?: (bufferPool?.borrowFloatArray(neededFloats) ?: FloatArray(neededFloats)).also { scratchFloatBuf = it }
            val halationRadius = if (compiled.vision.hasHalation) {
                HarmonixVisionProcessor.computeHalationKernelRadius(compiled.vision, resolutionScale)
            } else {
                0
            }
            CpuPixelEditProcessor.runRowParallel(0, height, computeDispatcher) { rs, re ->
                val isFullSpan = rs == 0 && re == height
                val chunkRowScratch = if (halationRadius > 0) {
                    if (isFullSpan) {
                        halationRowScratch ?: (bufferPool?.borrowFloatArray(width) ?: FloatArray(width)).also { halationRowScratch = it }
                    } else {
                        bufferPool?.borrowFloatArray(width)
                    }
                } else {
                    null
                }
                val chunkHorizScratch = if (halationRadius > 0) {
                    val winStart = max(0, rs - halationRadius)
                    val winEnd = min(height, re + halationRadius)
                    val needed = (winEnd - winStart) * width
                    if (isFullSpan) {
                        halationHorizScratch?.takeIf { it.size >= needed }
                            ?: (bufferPool?.borrowFloatArray(needed) ?: FloatArray(needed)).also { halationHorizScratch = it }
                    } else if (needed > 0) {
                        bufferPool?.borrowFloatArray(needed)
                    } else {
                        null
                    }
                } else {
                    null
                }
                try {
                    HarmonixVisionProcessor.applyVisionRows(
                        srcRgb = finalRgb,
                        dstRgb = dst,
                        width = width,
                        readRows = height,
                        interiorStartRow = rs,
                        interiorRows = re - rs,
                        vision = compiled.vision,
                        workingColorSpace = compiled.workingColorSpace,
                        resolutionScale = resolutionScale,
                        sourceStats = visionSourceStats,
                        excessRowScratch = chunkRowScratch,
                        halationHorizScratch = chunkHorizScratch,
                    )
                } finally {
                    if (!isFullSpan) {
                        bufferPool?.returnFloatArray(chunkRowScratch)
                        bufferPool?.returnFloatArray(chunkHorizScratch)
                    }
                }
            }
            finalRgb = dst
        }

        if (compiled.effects.hasFinishingEffects) {
            if (finalRgb === stageBFloat) {
                // Protect cached Stage B buffer from in-place Grain/Vignette mutation
                val dst = scratchFloatBuf ?: (bufferPool?.borrowFloatArray(neededFloats) ?: FloatArray(neededFloats)).also { scratchFloatBuf = it }
                System.arraycopy(stageBFloat, 0, dst, 0, neededFloats)
                finalRgb = dst
            }
            val cropTransform = EffectsMath.computeCropFrameTransform(
                sourceWidth = width,
                sourceHeight = height,
                geometry = if (applyCropFrameToFinishing) compiled.geometry else GeometryAdjustments.Default,
            )
            CpuPixelEditProcessor.runRowParallel(0, height, computeDispatcher) { outStart, outEnd ->
                EffectsMath.applyFinishingRows(
                    rgb = finalRgb,
                    width = width,
                    readRows = height,
                    interiorStartRow = outStart,
                    interiorRows = outEnd - outStart,
                    globalStartRow = outStart,
                    fullImageHeight = height,
                    effects = compiled.effects,
                    workingColorSpace = compiled.workingColorSpace,
                    cropTransform = cropTransform,
                )
            }
        }

        CpuPixelEditProcessor.runRowParallel(0, height, computeDispatcher) { rowStart, rowEnd ->
            CpuPixelEditProcessor.quantizeInteriorRows(
                sourcePixels = stageBMaskOutput,
                rgb = finalRgb,
                destinationPixels = destinationPixels,
                width = width,
                interiorStartRow = 0,
                outRowStart = rowStart,
                outRowEndExclusive = rowEnd,
                globalStartRow = 0,
                quantizationMode = quantizationMode,
            )
        }
    }

    private class IdentityRef<T : Any>(val value: T) {
        override fun equals(other: Any?): Boolean = other is IdentityRef<*> && other.value === value
        override fun hashCode(): Int = System.identityHashCode(value)
    }

    private data class StageAKey(
        val retouch: RetouchAdjustments,
        val faceReshape: FaceReshapeAdjustments,
        val selectedFace: DetectedFace?,
        val optics: OpticsAdjustments,
        val workingColorSpace: WorkingColorSpace,
    )

    private data class StageBMaskKey(
        val stageAKey: StageAKey,
        val masking: MaskingAdjustments,
        val subjectMaskRef: IdentityRef<SoftMaskBuffer>?,
        val workingColorSpace: WorkingColorSpace,
    )

    private data class PointAdjustmentsFingerprint(
        val exposure: Float,
        val brightness: Float,
        val contrast: Float,
        val highlights: Float,
        val shadows: Float,
        val whites: Float,
        val blacks: Float,
        val temperature: Float,
        val tint: Float,
        val saturation: Float,
        val vibrance: Float,
        val toneCurves: ToneCurveAdjustments,
        val hsl: HslAdjustments,
        val colorGrading: ColorGradingAdjustments,
    ) {
        companion object {
            fun from(adj: EditAdjustments) = PointAdjustmentsFingerprint(
                exposure = adj.exposure,
                brightness = adj.brightness,
                contrast = adj.contrast,
                highlights = adj.highlights,
                shadows = adj.shadows,
                whites = adj.whites,
                blacks = adj.blacks,
                temperature = adj.temperature,
                tint = adj.tint,
                saturation = adj.saturation,
                vibrance = adj.vibrance,
                toneCurves = adj.toneCurves,
                hsl = adj.hsl,
                colorGrading = adj.colorGrading,
            )
        }
    }

    private data class EffectsPresenceFingerprint(
        val texture: Float,
        val clarity: Float,
        val dehaze: Float,
        val glowAmount: Float,
    ) {
        companion object {
            fun from(effects: EffectsAdjustments) = EffectsPresenceFingerprint(
                texture = effects.texture,
                clarity = effects.clarity,
                dehaze = effects.dehaze,
                glowAmount = effects.glowAmount,
            )
        }
    }

    private data class StageBSpatialKey(
        val stageBMaskKey: StageBMaskKey,
        val pointFingerprint: PointAdjustmentsFingerprint,
        val detail: DetailAdjustments,
        val presenceFingerprint: EffectsPresenceFingerprint,
        val lensBlur: LensBlurAdjustments,
        val depthMapRef: IdentityRef<DepthMapBuffer>?,
        val workingColorSpace: WorkingColorSpace,
        val resolutionScale: Float,
        val needsVisionSourceStats: Boolean,
    )
}
