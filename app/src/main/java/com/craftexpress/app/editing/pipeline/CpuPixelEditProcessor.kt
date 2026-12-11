package com.craftexpress.app.editing.pipeline

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.depth.DepthMapBuffer
import com.craftexpress.app.editing.depth.OpticalDepthBlurProcessor
import com.craftexpress.app.editing.detail.DetailMath
import com.craftexpress.app.editing.effects.EffectsMath
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.face.FaceReshapeProcessor
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.masking.MaskingProcessor
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsMath
import com.craftexpress.app.editing.retouch.RetouchProcessor
import com.craftexpress.app.editing.vision.HarmonixVisionProcessor
import com.craftexpress.app.editing.vision.ReferenceColorMatchAnalyzer
import com.craftexpress.app.editing.vision.ReferenceColorStats
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

object CpuPixelEditProcessor {

    private const val PARALLEL_PIXEL_THRESHOLD = 65_536

    fun processArgbBuffer(
        source: IntArray,
        destination: IntArray,
        adjustments: EditAdjustments,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        quantizationMode: OutputQuantizer.QuantizationMode = OutputQuantizer.DEFAULT_MODE,
    ) {
        require(destination.size >= source.size) {
            "Destination buffer (${destination.size}) must be at least as large as source (${source.size})"
        }
        val compiled = AdjustmentMath.compile(adjustments, workingColorSpace)
        if (compiled.isIdentity) {
            System.arraycopy(source, 0, destination, 0, source.size)
            return
        }
        if (compiled.hasVision && source.isNotEmpty()) {
            processArgbBuffer(
                source = source,
                destination = destination,
                width = source.size,
                height = 1,
                adjustments = adjustments,
                workingColorSpace = workingColorSpace,
                quantizationMode = quantizationMode,
            )
            return
        }
        processRange(
            source = source,
            destination = destination,
            startInclusive = 0,
            endExclusive = source.size,
            compiled = compiled,
            pixelOffset = 0,
            quantizationMode = quantizationMode,
        )
    }

    fun processArgbBuffer(
        source: IntArray,
        destination: IntArray,
        width: Int,
        height: Int,
        adjustments: EditAdjustments,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        quantizationMode: OutputQuantizer.QuantizationMode = OutputQuantizer.DEFAULT_MODE,
        applyCropFrameToFinishing: Boolean = false,
        subjectMask: SoftMaskBuffer? = null,
        detectedFaces: List<DetectedFace> = emptyList(),
        depthMap: DepthMapBuffer? = null,
    ) {
        require(width > 0 && height > 0) { "Dimensions must be positive ($width x $height)" }
        val totalPixels = width * height
        require(source.size >= totalPixels && destination.size >= totalPixels) {
            "Source and destination buffers must hold at least $totalPixels pixels"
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
            System.arraycopy(source, 0, destination, 0, totalPixels)
            return
        }
        val retouchedSource = if (compiled.hasRetouch) {
            if (!applyFaceReshape && !compiled.hasOptics && !applyMasking && !compiled.hasPointChanges && !compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
                System.arraycopy(source, 0, destination, 0, totalPixels)
                RetouchProcessor.applyToArgbPixels(destination, width, height, compiled.retouch)
                return
            }
            IntArray(totalPixels).also { retouchOut ->
                System.arraycopy(source, 0, retouchOut, 0, totalPixels)
                RetouchProcessor.applyToArgbPixels(retouchOut, width, height, compiled.retouch)
            }
        } else {
            source
        }
        val faceReshapedSource = if (applyFaceReshape) {
            if (!compiled.hasOptics && !applyMasking && !compiled.hasPointChanges && !compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
                FaceReshapeProcessor.applyToArgbPixels(
                    source = retouchedSource,
                    destination = destination,
                    width = width,
                    height = height,
                    faceReshape = compiled.faceReshape,
                    face = selectedFace,
                )
                return
            }
            IntArray(totalPixels).also { faceOut ->
                FaceReshapeProcessor.applyToArgbPixels(
                    source = retouchedSource,
                    destination = faceOut,
                    width = width,
                    height = height,
                    faceReshape = compiled.faceReshape,
                    face = selectedFace,
                )
            }
        } else {
            retouchedSource
        }
        val opticsSource = if (compiled.hasOptics) {
            if (!applyMasking && !compiled.hasPointChanges && !compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
                OpticsMath.applyOpticsToArgbBuffer(
                    source = faceReshapedSource,
                    destination = destination,
                    width = width,
                    height = height,
                    optics = compiled.optics,
                    workingColorSpace = compiled.workingColorSpace,
                )
                return
            }
            IntArray(totalPixels).also { opticsOut ->
                OpticsMath.applyOpticsToArgbBuffer(
                    source = faceReshapedSource,
                    destination = opticsOut,
                    width = width,
                    height = height,
                    optics = compiled.optics,
                    workingColorSpace = compiled.workingColorSpace,
                )
            }
        } else {
            faceReshapedSource
        }
        val activeSource = if (applyMasking) {
            val nonNullMask = subjectMask!!
            if (!compiled.hasPointChanges && !compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
                MaskingProcessor.applyToArgbPixels(
                    source = opticsSource,
                    destination = destination,
                    width = width,
                    height = height,
                    masking = compiled.masking,
                    subjectMask = nonNullMask,
                    workingColorSpace = compiled.workingColorSpace,
                )
                return
            }
            IntArray(totalPixels).also { maskedOut ->
                MaskingProcessor.applyToArgbPixels(
                    source = opticsSource,
                    destination = maskedOut,
                    width = width,
                    height = height,
                    masking = compiled.masking,
                    subjectMask = nonNullMask,
                    workingColorSpace = compiled.workingColorSpace,
                )
            }
        } else {
            opticsSource
        }
        if (!compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
            processRange(
                source = activeSource,
                destination = destination,
                startInclusive = 0,
                endExclusive = totalPixels,
                compiled = compiled,
                pixelOffset = 0,
                quantizationMode = quantizationMode,
            )
            return
        }

        val visionSourceStats = if (compiled.vision.hasReferenceMatch) {
            computeVisionSourceStats(activeSource, totalPixels, compiled)
        } else {
            null
        }
        val resolutionScale = DetailMath.computeResolutionScale(width, height)
        val cropTransform = EffectsMath.computeCropFrameTransform(
            sourceWidth = width,
            sourceHeight = height,
            geometry = if (applyCropFrameToFinishing) compiled.geometry else GeometryAdjustments.Default,
        )
        processSpatialRegionSync(
            sourcePixels = activeSource,
            destinationPixels = destination,
            width = width,
            readRows = height,
            interiorStartRow = 0,
            interiorRows = height,
            globalStartRow = 0,
            fullImageHeight = height,
            compiled = compiled,
            resolutionScale = resolutionScale,
            cropTransform = cropTransform,
            quantizationMode = quantizationMode,
            visionSourceStats = visionSourceStats,
            depthMap = depthMap,
        )
    }

    suspend fun processArgbBufferParallel(
        source: IntArray,
        destination: IntArray,
        adjustments: EditAdjustments,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        quantizationMode: OutputQuantizer.QuantizationMode = OutputQuantizer.DEFAULT_MODE,
    ) {
        require(destination.size >= source.size) {
            "Destination buffer (${destination.size}) must be at least as large as source (${source.size})"
        }
        val compiled = AdjustmentMath.compile(adjustments, workingColorSpace)
        if (compiled.isIdentity) {
            System.arraycopy(source, 0, destination, 0, source.size)
            return
        }
        if (compiled.hasVision && source.isNotEmpty()) {
            processArgbBufferParallel(
                source = source,
                destination = destination,
                width = source.size,
                height = 1,
                adjustments = adjustments,
                dispatcher = dispatcher,
                workingColorSpace = workingColorSpace,
                quantizationMode = quantizationMode,
            )
            return
        }

        processCompiledRange(
            source = source,
            destination = destination,
            count = source.size,
            compiled = compiled,
            dispatcher = dispatcher,
            pixelOffset = 0,
            quantizationMode = quantizationMode,
        )
    }

    suspend fun processArgbBufferParallel(
        source: IntArray,
        destination: IntArray,
        width: Int,
        height: Int,
        adjustments: EditAdjustments,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        quantizationMode: OutputQuantizer.QuantizationMode = OutputQuantizer.DEFAULT_MODE,
        applyCropFrameToFinishing: Boolean = false,
        subjectMask: SoftMaskBuffer? = null,
        detectedFaces: List<DetectedFace> = emptyList(),
        depthMap: DepthMapBuffer? = null,
    ) {
        require(width > 0 && height > 0) { "Dimensions must be positive ($width x $height)" }
        val totalPixels = width * height
        require(source.size >= totalPixels && destination.size >= totalPixels) {
            "Source and destination buffers must hold at least $totalPixels pixels"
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
            System.arraycopy(source, 0, destination, 0, totalPixels)
            return
        }
        val retouchedSource = if (compiled.hasRetouch) {
            if (!applyFaceReshape && !compiled.hasOptics && !applyMasking && !compiled.hasPointChanges && !compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
                System.arraycopy(source, 0, destination, 0, totalPixels)
                RetouchProcessor.applyToArgbPixels(destination, width, height, compiled.retouch)
                return
            }
            IntArray(totalPixels).also { retouchOut ->
                System.arraycopy(source, 0, retouchOut, 0, totalPixels)
                RetouchProcessor.applyToArgbPixels(retouchOut, width, height, compiled.retouch)
            }
        } else {
            source
        }
        val faceReshapedSource = if (applyFaceReshape) {
            if (!compiled.hasOptics && !applyMasking && !compiled.hasPointChanges && !compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
                FaceReshapeProcessor.applyToArgbPixels(
                    source = retouchedSource,
                    destination = destination,
                    width = width,
                    height = height,
                    faceReshape = compiled.faceReshape,
                    face = selectedFace,
                )
                return
            }
            IntArray(totalPixels).also { faceOut ->
                FaceReshapeProcessor.applyToArgbPixels(
                    source = retouchedSource,
                    destination = faceOut,
                    width = width,
                    height = height,
                    faceReshape = compiled.faceReshape,
                    face = selectedFace,
                )
            }
        } else {
            retouchedSource
        }
        val opticsSource = if (compiled.hasOptics) {
            if (!applyMasking && !compiled.hasPointChanges && !compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
                OpticsMath.applyOpticsToArgbBufferParallel(
                    source = faceReshapedSource,
                    destination = destination,
                    width = width,
                    height = height,
                    optics = compiled.optics,
                    workingColorSpace = compiled.workingColorSpace,
                    dispatcher = dispatcher,
                )
                return
            }
            IntArray(totalPixels).also { opticsOut ->
                OpticsMath.applyOpticsToArgbBufferParallel(
                    source = faceReshapedSource,
                    destination = opticsOut,
                    width = width,
                    height = height,
                    optics = compiled.optics,
                    workingColorSpace = compiled.workingColorSpace,
                    dispatcher = dispatcher,
                )
            }
        } else {
            faceReshapedSource
        }
        val activeSource = if (applyMasking) {
            val nonNullMask = subjectMask!!
            if (!compiled.hasPointChanges && !compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
                MaskingProcessor.applyToArgbPixels(
                    source = opticsSource,
                    destination = destination,
                    width = width,
                    height = height,
                    masking = compiled.masking,
                    subjectMask = nonNullMask,
                    workingColorSpace = compiled.workingColorSpace,
                )
                return
            }
            IntArray(totalPixels).also { maskedOut ->
                MaskingProcessor.applyToArgbPixels(
                    source = opticsSource,
                    destination = maskedOut,
                    width = width,
                    height = height,
                    masking = compiled.masking,
                    subjectMask = nonNullMask,
                    workingColorSpace = compiled.workingColorSpace,
                )
            }
        } else {
            opticsSource
        }
        if (!compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
            processCompiledRange(
                source = activeSource,
                destination = destination,
                count = totalPixels,
                compiled = compiled,
                dispatcher = dispatcher,
                pixelOffset = 0,
                quantizationMode = quantizationMode,
            )
            return
        }

        val visionSourceStats = if (compiled.vision.hasReferenceMatch) {
            computeVisionSourceStats(activeSource, totalPixels, compiled)
        } else {
            null
        }
        val resolutionScale = DetailMath.computeResolutionScale(width, height)
        val cropTransform = EffectsMath.computeCropFrameTransform(
            sourceWidth = width,
            sourceHeight = height,
            geometry = if (applyCropFrameToFinishing) compiled.geometry else GeometryAdjustments.Default,
        )
        processSpatialRegion(
            sourcePixels = activeSource,
            destinationPixels = destination,
            width = width,
            readRows = height,
            interiorStartRow = 0,
            interiorRows = height,
            globalStartRow = 0,
            fullImageHeight = height,
            compiled = compiled,
            resolutionScale = resolutionScale,
            cropTransform = cropTransform,
            quantizationMode = quantizationMode,
            dispatcher = dispatcher,
            visionSourceStats = visionSourceStats,
            depthMap = depthMap,
        )
    }

    suspend fun processStripInPlace(
        pixels: IntArray,
        count: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        pixelOffset: Int = 0,
        quantizationMode: OutputQuantizer.QuantizationMode = OutputQuantizer.DEFAULT_MODE,
    ) {
        require(count in 0..pixels.size) {
            "Invalid strip pixel count $count for buffer size ${pixels.size}"
        }
        if (count == 0 || compiled.isIdentity) return
        coroutineContext.ensureActive()
        processCompiledRange(
            source = pixels,
            destination = pixels,
            count = count,
            compiled = compiled,
            dispatcher = dispatcher,
            pixelOffset = pixelOffset,
            quantizationMode = quantizationMode,
        )
    }

    internal fun processStripInPlaceSync(
        pixels: IntArray,
        count: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
        pixelOffset: Int = 0,
        quantizationMode: OutputQuantizer.QuantizationMode = OutputQuantizer.DEFAULT_MODE,
    ) {
        require(count in 0..pixels.size) {
            "Invalid strip pixel count $count for buffer size ${pixels.size}"
        }
        if (count == 0 || compiled.isIdentity) return
        processRange(
            source = pixels,
            destination = pixels,
            startInclusive = 0,
            endExclusive = count,
            compiled = compiled,
            pixelOffset = pixelOffset,
            quantizationMode = quantizationMode,
        )
    }

    internal suspend fun processSpatialRegion(
        sourcePixels: IntArray,
        destinationPixels: IntArray,
        width: Int,
        readRows: Int,
        interiorStartRow: Int,
        interiorRows: Int,
        globalStartRow: Int,
        fullImageHeight: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
        resolutionScale: Float,
        cropTransform: EffectsMath.CropFrameTransform,
        quantizationMode: OutputQuantizer.QuantizationMode,
        dispatcher: CoroutineDispatcher,
        visionSourceStats: ReferenceColorStats? = null,
        depthMap: DepthMapBuffer? = null,
    ) {
        val totalReadPixels = width * readRows
        if (totalReadPixels < PARALLEL_PIXEL_THRESHOLD) {
            processSpatialRegionSync(
                sourcePixels = sourcePixels,
                destinationPixels = destinationPixels,
                width = width,
                readRows = readRows,
                interiorStartRow = interiorStartRow,
                interiorRows = interiorRows,
                globalStartRow = globalStartRow,
                fullImageHeight = fullImageHeight,
                compiled = compiled,
                resolutionScale = resolutionScale,
                cropTransform = cropTransform,
                quantizationMode = quantizationMode,
                visionSourceStats = visionSourceStats,
                depthMap = depthMap,
            )
            return
        }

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

        val bufA = FloatArray(totalReadPixels * 3)
        var bufB: FloatArray? = null
        fun spareFor(current: FloatArray): FloatArray {
            if (current !== bufA) return bufA
            val b = bufB ?: FloatArray(totalReadPixels * 3).also { bufB = it }
            return b
        }

        runRowParallel(0, readRows, dispatcher) { rowStart, rowEnd ->
            pointProcessToFloatRgb(sourcePixels, bufA, width, rowStart, rowEnd, compiled)
        }

        var current = bufA

        if (detail.hasNoiseReduction) {
            val downstreamHalo = hSharp + hDehaze + hClarity + hTexture + hGlow + hLensBlur + hVision
            val s = max(0, interiorStartRow - downstreamHalo)
            val e = min(readRows, interiorStartRow + interiorRows + downstreamHalo)
            val dst = spareFor(current)
            runRowParallel(s, e, dispatcher) { rs, re ->
                DetailMath.applyNoiseReductionRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    height = readRows,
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
            val s = max(0, interiorStartRow - downstreamHalo)
            val e = min(readRows, interiorStartRow + interiorRows + downstreamHalo)
            val dst = spareFor(current)
            runRowParallel(s, e, dispatcher) { rs, re ->
                DetailMath.applySharpeningRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    height = readRows,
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
            val s = max(0, interiorStartRow - downstreamHalo)
            val e = min(readRows, interiorStartRow + interiorRows + downstreamHalo)
            val dst = spareFor(current)
            runRowParallel(s, e, dispatcher) { rs, re ->
                EffectsMath.applyDehazeRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    height = readRows,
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
            val s = max(0, interiorStartRow - downstreamHalo)
            val e = min(readRows, interiorStartRow + interiorRows + downstreamHalo)
            val dst = spareFor(current)
            runRowParallel(s, e, dispatcher) { rs, re ->
                EffectsMath.applyClarityRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    height = readRows,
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
            val s = max(0, interiorStartRow - downstreamHalo)
            val e = min(readRows, interiorStartRow + interiorRows + downstreamHalo)
            val dst = spareFor(current)
            runRowParallel(s, e, dispatcher) { rs, re ->
                EffectsMath.applyTextureRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    height = readRows,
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
            val s = max(0, interiorStartRow - downstreamHalo)
            val e = min(readRows, interiorStartRow + interiorRows + downstreamHalo)
            val dst = spareFor(current)
            runRowParallel(s, e, dispatcher) { rs, re ->
                EffectsMath.applyGlowRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    height = readRows,
                    startRow = rs,
                    endRowExclusive = re,
                    effects = effects,
                    workingColorSpace = compiled.workingColorSpace,
                    resolutionScale = resolutionScale,
                )
            }
            current = dst
        }

        if (applyLensBlur) {
            val nonNullDepth = depthMap!!
            val s = max(0, interiorStartRow - hVision)
            val e = min(readRows, interiorStartRow + interiorRows + hVision)
            val dst = spareFor(current)
            runRowParallel(s, e, dispatcher) { rs, re ->
                OpticalDepthBlurProcessor.applyLensBlurRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    readRows = readRows,
                    startRow = rs,
                    endRowExclusive = re,
                    interiorStartRow = interiorStartRow,
                    globalStartRow = globalStartRow,
                    fullImageHeight = fullImageHeight,
                    lensBlur = compiled.lensBlur,
                    depthMap = nonNullDepth,
                    workingColorSpace = compiled.workingColorSpace,
                    resolutionScale = resolutionScale,
                )
            }
            current = dst
        }

        if (compiled.hasVision) {
            val s = interiorStartRow
            val e = min(readRows, interiorStartRow + interiorRows)
            val dst = spareFor(current)
            runRowParallel(s, e, dispatcher) { rs, re ->
                HarmonixVisionProcessor.applyVisionRows(
                    srcRgb = current,
                    dstRgb = dst,
                    width = width,
                    readRows = readRows,
                    interiorStartRow = rs,
                    interiorRows = re - rs,
                    vision = compiled.vision,
                    workingColorSpace = compiled.workingColorSpace,
                    resolutionScale = resolutionScale,
                    sourceStats = visionSourceStats,
                )
            }
            current = dst
        }

        if (effects.hasFinishingEffects) {
            runRowParallel(0, interiorRows, dispatcher) { outStart, outEnd ->
                EffectsMath.applyFinishingRows(
                    rgb = current,
                    width = width,
                    readRows = readRows,
                    interiorStartRow = interiorStartRow + outStart,
                    interiorRows = outEnd - outStart,
                    globalStartRow = globalStartRow + outStart,
                    fullImageHeight = fullImageHeight,
                    effects = effects,
                    workingColorSpace = compiled.workingColorSpace,
                    cropTransform = cropTransform,
                )
            }
        }

        runRowParallel(0, interiorRows, dispatcher) { rowStart, rowEnd ->
            quantizeInteriorRows(
                sourcePixels = sourcePixels,
                rgb = current,
                destinationPixels = destinationPixels,
                width = width,
                interiorStartRow = interiorStartRow,
                outRowStart = rowStart,
                outRowEndExclusive = rowEnd,
                globalStartRow = globalStartRow,
                quantizationMode = quantizationMode,
            )
        }
    }

    internal fun processSpatialRegionSync(
        sourcePixels: IntArray,
        destinationPixels: IntArray,
        width: Int,
        readRows: Int,
        interiorStartRow: Int,
        interiorRows: Int,
        globalStartRow: Int,
        fullImageHeight: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
        resolutionScale: Float,
        cropTransform: EffectsMath.CropFrameTransform,
        quantizationMode: OutputQuantizer.QuantizationMode,
        visionSourceStats: ReferenceColorStats? = null,
        depthMap: DepthMapBuffer? = null,
        scratchBufA: FloatArray? = null,
        scratchBufB: FloatArray? = null,
        halationRowScratch: FloatArray? = null,
        halationHorizScratch: FloatArray? = null,
    ) {
        val totalReadPixels = width * readRows
        val neededFloats = totalReadPixels * 3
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

        val bufA = if (scratchBufA != null && scratchBufA.size >= neededFloats) scratchBufA else FloatArray(neededFloats)
        var bufB: FloatArray? = scratchBufB?.takeIf { it.size >= neededFloats }
        fun spareFor(current: FloatArray): FloatArray {
            if (current !== bufA) return bufA
            val b = bufB ?: FloatArray(neededFloats).also { bufB = it }
            return b
        }

        pointProcessToFloatRgb(sourcePixels, bufA, width, 0, readRows, compiled)
        var current = bufA

        if (detail.hasNoiseReduction) {
            val downstreamHalo = hSharp + hDehaze + hClarity + hTexture + hGlow + hLensBlur + hVision
            val s = max(0, interiorStartRow - downstreamHalo)
            val e = min(readRows, interiorStartRow + interiorRows + downstreamHalo)
            val dst = spareFor(current)
            DetailMath.applyNoiseReductionRows(
                srcRgb = current,
                dstRgb = dst,
                width = width,
                height = readRows,
                startRow = s,
                endRowExclusive = e,
                detail = detail,
                workingColorSpace = compiled.workingColorSpace,
                resolutionScale = resolutionScale,
            )
            current = dst
        }

        if (detail.hasSharpening) {
            val downstreamHalo = hDehaze + hClarity + hTexture + hGlow + hLensBlur + hVision
            val s = max(0, interiorStartRow - downstreamHalo)
            val e = min(readRows, interiorStartRow + interiorRows + downstreamHalo)
            val dst = spareFor(current)
            DetailMath.applySharpeningRows(
                srcRgb = current,
                dstRgb = dst,
                width = width,
                height = readRows,
                startRow = s,
                endRowExclusive = e,
                detail = detail,
                workingColorSpace = compiled.workingColorSpace,
                resolutionScale = resolutionScale,
            )
            current = dst
        }

        if (effects.hasDehaze) {
            val downstreamHalo = hClarity + hTexture + hGlow + hLensBlur + hVision
            val s = max(0, interiorStartRow - downstreamHalo)
            val e = min(readRows, interiorStartRow + interiorRows + downstreamHalo)
            val dst = spareFor(current)
            EffectsMath.applyDehazeRows(
                srcRgb = current,
                dstRgb = dst,
                width = width,
                height = readRows,
                startRow = s,
                endRowExclusive = e,
                effects = effects,
                workingColorSpace = compiled.workingColorSpace,
                resolutionScale = resolutionScale,
            )
            current = dst
        }

        if (effects.hasClarity) {
            val downstreamHalo = hTexture + hGlow + hLensBlur + hVision
            val s = max(0, interiorStartRow - downstreamHalo)
            val e = min(readRows, interiorStartRow + interiorRows + downstreamHalo)
            val dst = spareFor(current)
            EffectsMath.applyClarityRows(
                srcRgb = current,
                dstRgb = dst,
                width = width,
                height = readRows,
                startRow = s,
                endRowExclusive = e,
                effects = effects,
                workingColorSpace = compiled.workingColorSpace,
                resolutionScale = resolutionScale,
            )
            current = dst
        }

        if (effects.hasTexture) {
            val downstreamHalo = hGlow + hLensBlur + hVision
            val s = max(0, interiorStartRow - downstreamHalo)
            val e = min(readRows, interiorStartRow + interiorRows + downstreamHalo)
            val dst = spareFor(current)
            EffectsMath.applyTextureRows(
                srcRgb = current,
                dstRgb = dst,
                width = width,
                height = readRows,
                startRow = s,
                endRowExclusive = e,
                effects = effects,
                workingColorSpace = compiled.workingColorSpace,
                resolutionScale = resolutionScale,
            )
            current = dst
        }

        if (effects.hasGlow) {
            val downstreamHalo = hLensBlur + hVision
            val s = max(0, interiorStartRow - downstreamHalo)
            val e = min(readRows, interiorStartRow + interiorRows + downstreamHalo)
            val dst = spareFor(current)
            EffectsMath.applyGlowRows(
                srcRgb = current,
                dstRgb = dst,
                width = width,
                height = readRows,
                startRow = s,
                endRowExclusive = e,
                effects = effects,
                workingColorSpace = compiled.workingColorSpace,
                resolutionScale = resolutionScale,
            )
            current = dst
        }

        if (applyLensBlur) {
            val nonNullDepth = depthMap!!
            val s = max(0, interiorStartRow - hVision)
            val e = min(readRows, interiorStartRow + interiorRows + hVision)
            val dst = spareFor(current)
            OpticalDepthBlurProcessor.applyLensBlurRows(
                srcRgb = current,
                dstRgb = dst,
                width = width,
                readRows = readRows,
                startRow = s,
                endRowExclusive = e,
                interiorStartRow = interiorStartRow,
                globalStartRow = globalStartRow,
                fullImageHeight = fullImageHeight,
                lensBlur = compiled.lensBlur,
                depthMap = nonNullDepth,
                workingColorSpace = compiled.workingColorSpace,
                resolutionScale = resolutionScale,
            )
            current = dst
        }

        if (compiled.hasVision) {
            val s = interiorStartRow
            val e = min(readRows, interiorStartRow + interiorRows)
            val dst = spareFor(current)
            HarmonixVisionProcessor.applyVisionRows(
                srcRgb = current,
                dstRgb = dst,
                width = width,
                readRows = readRows,
                interiorStartRow = s,
                interiorRows = e - s,
                vision = compiled.vision,
                workingColorSpace = compiled.workingColorSpace,
                resolutionScale = resolutionScale,
                sourceStats = visionSourceStats,
                excessRowScratch = halationRowScratch,
                halationHorizScratch = halationHorizScratch,
            )
            current = dst
        }

        if (effects.hasFinishingEffects) {
            EffectsMath.applyFinishingRows(
                rgb = current,
                width = width,
                readRows = readRows,
                interiorStartRow = interiorStartRow,
                interiorRows = interiorRows,
                globalStartRow = globalStartRow,
                fullImageHeight = fullImageHeight,
                effects = effects,
                workingColorSpace = compiled.workingColorSpace,
                cropTransform = cropTransform,
            )
        }

        quantizeInteriorRows(
            sourcePixels = sourcePixels,
            rgb = current,
            destinationPixels = destinationPixels,
            width = width,
            interiorStartRow = interiorStartRow,
            outRowStart = 0,
            outRowEndExclusive = interiorRows,
            globalStartRow = globalStartRow,
            quantizationMode = quantizationMode,
        )
    }

    internal fun computeWorkerCount(
        availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
    ): Int = availableProcessors.coerceIn(2, 6)

    internal suspend fun runRowParallel(
        startRow: Int,
        endRowExclusive: Int,
        dispatcher: CoroutineDispatcher,
        block: (chunkStartRow: Int, chunkEndRowExclusive: Int) -> Unit,
    ) {
        val rowCount = endRowExclusive - startRow
        if (rowCount <= 1) {
            if (rowCount == 1) block(startRow, endRowExclusive)
            return
        }
        val workers = computeWorkerCount().coerceAtMost(rowCount)
        val chunkRows = (rowCount + workers - 1) / workers
        coroutineScope {
            (0 until workers).mapNotNull { workerIndex ->
                val s = startRow + workerIndex * chunkRows
                if (s >= endRowExclusive) {
                    null
                } else {
                    val e = minOf(s + chunkRows, endRowExclusive)
                    async(dispatcher) {
                        coroutineContext.ensureActive()
                        block(s, e)
                    }
                }
            }.awaitAll()
        }
    }

    internal fun pointProcessToFloatRgb(
        sourcePixels: IntArray,
        dstRgb: FloatArray,
        width: Int,
        rowStart: Int,
        rowEndExclusive: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
    ) {
        val outRgb = FloatArray(3)
        val scratchWeights = FloatArray(3)
        val startIdx = rowStart * width
        val endIdx = rowEndExclusive * width
        for (i in startIdx until endIdx) {
            val argb = sourcePixels[i]
            val r = ((argb ushr 16) and 0xFF) * INV_255
            val g = ((argb ushr 8) and 0xFF) * INV_255
            val b = (argb and 0xFF) * INV_255

            AdjustmentMath.processRgb(r, g, b, compiled, outRgb, scratchWeights)

            val dstBase = i * 3
            dstRgb[dstBase] = outRgb[0]
            dstRgb[dstBase + 1] = outRgb[1]
            dstRgb[dstBase + 2] = outRgb[2]
        }
    }

    internal fun quantizeInteriorRows(
        sourcePixels: IntArray,
        rgb: FloatArray,
        destinationPixels: IntArray,
        width: Int,
        interiorStartRow: Int,
        outRowStart: Int,
        outRowEndExclusive: Int,
        globalStartRow: Int,
        quantizationMode: OutputQuantizer.QuantizationMode,
    ) {
        val applyDither = quantizationMode == OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC
        for (outRow in outRowStart until outRowEndExclusive) {
            val localRowOffset = (interiorStartRow + outRow) * width
            val outRowOffset = outRow * width
            val globalRowOffset = (globalStartRow + outRow) * width
            for (x in 0 until width) {
                val srcIdx = localRowOffset + x
                val a = sourcePixels[srcIdx] and -0x1000000
                val rgbBase = srcIdx * 3
                val ditherOffset = if (applyDither) {
                    OutputQuantizer.tpdfOffset(globalRowOffset + x)
                } else {
                    0f
                }
                val outR = OutputQuantizer.quantizeChannel(rgb[rgbBase], ditherOffset)
                val outG = OutputQuantizer.quantizeChannel(rgb[rgbBase + 1], ditherOffset)
                val outB = OutputQuantizer.quantizeChannel(rgb[rgbBase + 2], ditherOffset)
                destinationPixels[outRowOffset + x] = a or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    internal suspend fun processCompiledRange(
        source: IntArray,
        destination: IntArray,
        count: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
        dispatcher: CoroutineDispatcher,
        pixelOffset: Int,
        quantizationMode: OutputQuantizer.QuantizationMode,
    ) {
        if (count < PARALLEL_PIXEL_THRESHOLD) {
            processRange(source, destination, 0, count, compiled, pixelOffset, quantizationMode)
            return
        }

        val workers = computeWorkerCount()
        val chunkSize = (count + workers - 1) / workers

        coroutineScope {
            (0 until workers).mapNotNull { workerIndex ->
                val start = workerIndex * chunkSize
                if (start >= count) {
                    null
                } else {
                    val end = minOf(start + chunkSize, count)
                    async(dispatcher) {
                        coroutineContext.ensureActive()
                        processRange(source, destination, start, end, compiled, pixelOffset, quantizationMode)
                    }
                }
            }.awaitAll()
        }
    }

    internal fun processRange(
        source: IntArray,
        destination: IntArray,
        startInclusive: Int,
        endExclusive: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
        pixelOffset: Int,
        quantizationMode: OutputQuantizer.QuantizationMode,
    ) {
        val outRgb = FloatArray(3)
        val scratchWeights = FloatArray(3)
        val applyDither = quantizationMode == OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC
        for (i in startInclusive until endExclusive) {
            val argb = source[i]
            val a = argb and -0x1000000
            val r = ((argb ushr 16) and 0xFF) * INV_255
            val g = ((argb ushr 8) and 0xFF) * INV_255
            val b = (argb and 0xFF) * INV_255

            AdjustmentMath.processRgb(r, g, b, compiled, outRgb, scratchWeights)

            val ditherOffset = if (applyDither) OutputQuantizer.tpdfOffset(pixelOffset + i) else 0f
            val outR = OutputQuantizer.quantizeChannel(outRgb[0], ditherOffset)
            val outG = OutputQuantizer.quantizeChannel(outRgb[1], ditherOffset)
            val outB = OutputQuantizer.quantizeChannel(outRgb[2], ditherOffset)

            destination[i] = a or (outR shl 16) or (outG shl 8) or outB
        }
    }

    internal fun computeVisionSourceStats(
        pixels: IntArray,
        totalPixels: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
    ): ReferenceColorStats {
        val acc = ReferenceColorMatchAnalyzer.StatsAccumulator()
        accumulatePointProcessedStats(acc, pixels, totalPixels, compiled)
        return acc.build()
    }

    internal fun accumulatePointProcessedStats(
        acc: ReferenceColorMatchAnalyzer.StatsAccumulator,
        pixels: IntArray,
        count: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
    ) {
        if (!compiled.hasPointChanges) {
            acc.addArgbPixels(pixels, offset = 0, count = count)
            return
        }
        val outRgb = FloatArray(3)
        val scratchWeights = if (compiled.hasColorGrading) FloatArray(3) else FloatArray(0)
        for (i in 0 until count) {
            val argb = pixels[i]
            if ((argb ushr 24) == 0) continue
            val r = ((argb ushr 16) and 0xFF) * INV_255
            val g = ((argb ushr 8) and 0xFF) * INV_255
            val b = (argb and 0xFF) * INV_255
            AdjustmentMath.processRgb(r, g, b, compiled, outRgb, scratchWeights)
            acc.addSrgb(outRgb[0], outRgb[1], outRgb[2])
        }
    }

    private const val INV_255 = 1f / 255f
}
