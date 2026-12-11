package com.craftexpress.app.editing.export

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
import com.craftexpress.app.editing.pipeline.AdjustmentMath
import com.craftexpress.app.editing.pipeline.CpuPixelEditProcessor
import com.craftexpress.app.editing.pipeline.OutputQuantizer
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

/**
 * Processes an image in bounded horizontal scanline strips using a bounded worker count (`1..3`)
 * and pooled scratch buffers ([StripBufferPool]) for 4 GB RAM safety on Android.
 *
 * Unmodified rolling halo rows are read sequentially before workers compute in parallel and write
 * strips in strict order, guaranteeing 100% bit-exact output identical to single-threaded full-buffer
 * processing (including coordinate-seeded Grain PRNG and TPDF dithering) with zero horizontal seams.
 */
object StripPixelEditProcessor {

    const val DEFAULT_STRIP_HEIGHT = 64

    fun defaultWorkerCount(): Int =
        (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 3)

    suspend fun processPixelsByStrips(
        width: Int,
        height: Int,
        adjustments: EditAdjustments,
        stripHeight: Int = DEFAULT_STRIP_HEIGHT,
        useDisplayP3Luminance: Boolean = false,
        workingColorSpace: WorkingColorSpace? = null,
        quantizationMode: OutputQuantizer.QuantizationMode = OutputQuantizer.DEFAULT_MODE,
        readStrip: (y: Int, rows: Int, buffer: IntArray) -> Unit,
        writeStrip: (y: Int, rows: Int, buffer: IntArray) -> Unit,
        onProgress: (Float) -> Unit = {},
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        subjectMask: SoftMaskBuffer? = null,
        detectedFaces: List<DetectedFace> = emptyList(),
        depthMap: DepthMapBuffer? = null,
        maxWorkers: Int = defaultWorkerCount(),
        bufferPool: StripBufferPool? = null,
    ) {
        require(width > 0 && height > 0) { "Dimensions must be positive ($width x $height)" }
        require(stripHeight > 0) { "stripHeight must be positive" }

        val effectiveSpace = workingColorSpace ?: if (useDisplayP3Luminance) {
            WorkingColorSpace.DISPLAY_P3
        } else {
            WorkingColorSpace.SRGB
        }
        val compiled = AdjustmentMath.compile(
            adjustments = adjustments,
            workingColorSpace = effectiveSpace,
        )
        if (compiled.isIdentity) {
            onProgress(1f)
            return
        }

        val effectiveStripHeight = minOf(stripHeight, height)
        val workerCount = maxWorkers.coerceIn(1, 3)
        val pool = bufferPool ?: StripBufferPool()

        try {
            val selectedFace = if (compiled.hasFaceReshape && detectedFaces.isNotEmpty()) {
                detectedFaces.getOrNull(compiled.faceReshape.faceIndex) ?: detectedFaces.firstOrNull()
            } else {
                null
            }
            val applyFaceReshape = compiled.hasFaceReshape && selectedFace != null
            val applyLensBlur = compiled.hasLensBlur && depthMap != null

            var effectiveReadStrip = readStrip
            if (compiled.hasRetouch || applyFaceReshape || compiled.hasOptics) {
                val rawSource = IntArray(width * height)
                val tempRead = pool.borrowIntArray(width * effectiveStripHeight)
                try {
                    var ry = 0
                    while (ry < height) {
                        coroutineContext.ensureActive()
                        val rows = minOf(effectiveStripHeight, height - ry)
                        readStrip(ry, rows, tempRead)
                        System.arraycopy(tempRead, 0, rawSource, ry * width, rows * width)
                        ry += rows
                    }
                } finally {
                    pool.returnIntArray(tempRead)
                }

                if (compiled.hasRetouch) {
                    RetouchProcessor.applyToArgbPixels(rawSource, width, height, compiled.retouch)
                }
                val postFaceBuffer = if (applyFaceReshape) {
                    val warped = IntArray(width * height)
                    FaceReshapeProcessor.applyToArgbPixels(
                        source = rawSource,
                        destination = warped,
                        width = width,
                        height = height,
                        faceReshape = compiled.faceReshape,
                        face = selectedFace,
                    )
                    warped
                } else {
                    rawSource
                }

                val preprocessedBuffer = if (compiled.hasOptics) {
                    val opticsBuffer = IntArray(width * height)
                    OpticsMath.processOpticsByStrips(
                        width = width,
                        height = height,
                        optics = compiled.optics,
                        workingColorSpace = effectiveSpace,
                        stripHeight = effectiveStripHeight,
                        readSourceRows = { startRow, rowCount, buf ->
                            System.arraycopy(postFaceBuffer, startRow * width, buf, 0, rowCount * width)
                        },
                        writeOutputRows = { startRow, rowCount, buf ->
                            System.arraycopy(buf, 0, opticsBuffer, startRow * width, rowCount * width)
                        },
                        dispatcher = dispatcher,
                    )
                    opticsBuffer
                } else {
                    postFaceBuffer
                }

                if (!compiled.hasPointChanges && !compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
                    val writeOutBuf = pool.borrowIntArray(width * effectiveStripHeight)
                    try {
                        var wy = 0
                        while (wy < height) {
                            coroutineContext.ensureActive()
                            val rows = minOf(effectiveStripHeight, height - wy)
                            System.arraycopy(preprocessedBuffer, wy * width, writeOutBuf, 0, rows * width)
                            writeStrip(wy, rows, writeOutBuf)
                            wy += rows
                            onProgress(wy.toFloat() / height.toFloat())
                        }
                    } finally {
                        pool.returnIntArray(writeOutBuf)
                    }
                    return
                }

                effectiveReadStrip = { y, rows, buffer ->
                    System.arraycopy(preprocessedBuffer, y * width, buffer, 0, rows * width)
                }
            }

            val applyMasking = compiled.hasMasking && subjectMask != null
            val maskHalo = if (applyMasking) {
                MaskingProcessor.computeHaloRows(compiled.masking, width, height)
            } else {
                0
            }

            val visionSourceStats = if (compiled.vision.hasReferenceMatch) {
                computeStreamingVisionStats(
                    width = width,
                    height = height,
                    stripHeight = effectiveStripHeight,
                    compiled = compiled,
                    effectiveSpace = effectiveSpace,
                    applyMasking = applyMasking,
                    maskHalo = maskHalo,
                    subjectMask = subjectMask,
                    readStrip = effectiveReadStrip,
                    pool = pool,
                )
            } else {
                null
            }

            if (applyMasking) {
                processMaskedStripsBatched(
                    width = width,
                    height = height,
                    stripHeight = effectiveStripHeight,
                    compiled = compiled,
                    effectiveSpace = effectiveSpace,
                    subjectMask = subjectMask!!,
                    maskHalo = maskHalo,
                    applyLensBlur = applyLensBlur,
                    depthMap = depthMap,
                    visionSourceStats = visionSourceStats,
                    quantizationMode = quantizationMode,
                    readStrip = effectiveReadStrip,
                    writeStrip = writeStrip,
                    onProgress = onProgress,
                    dispatcher = dispatcher,
                    workerCount = workerCount,
                    pool = pool,
                )
                return
            }

            if (!compiled.hasSpatialChanges && !compiled.hasFinishingEffects && !compiled.hasVision && !applyLensBlur) {
                processPointOnlyStripsBatched(
                    width = width,
                    height = height,
                    stripHeight = effectiveStripHeight,
                    compiled = compiled,
                    quantizationMode = quantizationMode,
                    readStrip = effectiveReadStrip,
                    writeStrip = writeStrip,
                    onProgress = onProgress,
                    dispatcher = dispatcher,
                    workerCount = workerCount,
                    pool = pool,
                )
                return
            }

            processSpatialStripsBatched(
                width = width,
                height = height,
                stripHeight = effectiveStripHeight,
                compiled = compiled,
                applyLensBlur = applyLensBlur,
                depthMap = depthMap,
                visionSourceStats = visionSourceStats,
                quantizationMode = quantizationMode,
                readStrip = effectiveReadStrip,
                writeStrip = writeStrip,
                onProgress = onProgress,
                dispatcher = dispatcher,
                workerCount = workerCount,
                pool = pool,
            )
        } finally {
            pool.clear()
        }
    }

    private suspend fun processPointOnlyStripsBatched(
        width: Int,
        height: Int,
        stripHeight: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
        quantizationMode: OutputQuantizer.QuantizationMode,
        readStrip: (y: Int, rows: Int, buffer: IntArray) -> Unit,
        writeStrip: (y: Int, rows: Int, buffer: IntArray) -> Unit,
        onProgress: (Float) -> Unit,
        dispatcher: CoroutineDispatcher,
        workerCount: Int,
        pool: StripBufferPool,
    ) {
        val stripBucketSize = width * stripHeight
        val batch = ArrayList<PointStripTask>(workerCount)
        var y = 0

        try {
            while (y < height) {
                coroutineContext.ensureActive()
                batch.clear()

                var slot = 0
                while (slot < workerCount && y < height) {
                    val rows = minOf(stripHeight, height - y)
                    val buf = pool.borrowIntArray(stripBucketSize)
                    readStrip(y, rows, buf)
                    batch += PointStripTask(y = y, rows = rows, buffer = buf)
                    y += rows
                    slot++
                }

                if (batch.size == 1) {
                    val t = batch[0]
                    val buf = t.buffer!!
                    CpuPixelEditProcessor.processStripInPlaceSync(
                        pixels = buf,
                        count = width * t.rows,
                        compiled = compiled,
                        pixelOffset = t.y * width,
                        quantizationMode = quantizationMode,
                    )
                } else {
                    coroutineScope {
                        batch.map { t ->
                            async(dispatcher) {
                                CpuPixelEditProcessor.processStripInPlaceSync(
                                    pixels = t.buffer!!,
                                    count = width * t.rows,
                                    compiled = compiled,
                                    pixelOffset = t.y * width,
                                    quantizationMode = quantizationMode,
                                )
                            }
                        }.awaitAll()
                    }
                }

                for (i in batch.indices) {
                    val t = batch[i]
                    val buf = t.buffer!!
                    writeStrip(t.y, t.rows, buf)
                    pool.returnIntArray(buf)
                    t.buffer = null
                    onProgress((t.y + t.rows).toFloat() / height.toFloat())
                }
            }
        } finally {
            for (i in batch.indices) {
                pool.returnIntArray(batch[i].buffer)
            }
        }
    }

    private suspend fun processSpatialStripsBatched(
        width: Int,
        height: Int,
        stripHeight: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
        applyLensBlur: Boolean,
        depthMap: DepthMapBuffer?,
        visionSourceStats: ReferenceColorStats?,
        quantizationMode: OutputQuantizer.QuantizationMode,
        readStrip: (y: Int, rows: Int, buffer: IntArray) -> Unit,
        writeStrip: (y: Int, rows: Int, buffer: IntArray) -> Unit,
        onProgress: (Float) -> Unit,
        dispatcher: CoroutineDispatcher,
        workerCount: Int,
        pool: StripBufferPool,
    ) {
        val resolutionScale = DetailMath.computeResolutionScale(width, height)
        val halo = DetailMath.computeTotalHaloRows(compiled.detail, resolutionScale) +
            EffectsMath.computeTotalHaloRows(compiled.effects, resolutionScale) +
            (if (applyLensBlur) OpticalDepthBlurProcessor.computeHaloRows(compiled.lensBlur, resolutionScale) else 0) +
            HarmonixVisionProcessor.computeHaloRows(compiled.vision, resolutionScale)
        val cropTransform = EffectsMath.computeCropFrameTransform(
            sourceWidth = width,
            sourceHeight = height,
            geometry = GeometryAdjustments.Default,
        )

        val prevRawRows = if (halo > 0) IntArray(width * halo) else IntArray(0)
        var prevCount = 0

        val readBucketSize = width * (stripHeight + 2 * halo)
        val writeBucketSize = width * stripHeight
        val futureBuf = pool.borrowIntArray(width * (stripHeight + halo))
        val batch = ArrayList<SpatialStripTask>(workerCount)
        var y = 0

        try {
            while (y < height) {
                coroutineContext.ensureActive()
                batch.clear()

                var slot = 0
                while (slot < workerCount && y < height) {
                    val rows = minOf(stripHeight, height - y)
                    val readBuf = pool.borrowIntArray(readBucketSize)
                    val writeBuf = pool.borrowIntArray(writeBucketSize)

                    val topHalo = prevCount
                    if (topHalo > 0) {
                        System.arraycopy(prevRawRows, 0, readBuf, 0, topHalo * width)
                    }
                    val futureRows = minOf(height - y, rows + halo)
                    readStrip(y, futureRows, futureBuf)
                    System.arraycopy(futureBuf, 0, readBuf, topHalo * width, futureRows * width)

                    val nextPrevCount = if (halo > 0) minOf(halo, y + rows) else 0
                    if (nextPrevCount > 0) {
                        val srcRowStart = topHalo + rows - nextPrevCount
                        System.arraycopy(readBuf, srcRowStart * width, prevRawRows, 0, nextPrevCount * width)
                    }
                    prevCount = nextPrevCount

                    batch += SpatialStripTask(
                        y = y,
                        rows = rows,
                        readRows = topHalo + futureRows,
                        interiorStartRow = topHalo,
                        readBuf = readBuf,
                        writeBuf = writeBuf,
                    )
                    y += rows
                    slot++
                }

                val runTask: (SpatialStripTask) -> Unit = { task ->
                    val readPixels = width * task.readRows
                    val neededFloats = readPixels * 3
                    val scratchA = pool.borrowFloatArray(neededFloats)
                    val scratchB = pool.borrowFloatArray(neededFloats)
                    val halationRow = if (compiled.vision.hasHalation) pool.borrowFloatArray(width) else null
                    val halationHoriz = if (compiled.vision.hasHalation) pool.borrowFloatArray(readPixels) else null
                    try {
                        CpuPixelEditProcessor.processSpatialRegionSync(
                            sourcePixels = task.readBuf!!,
                            destinationPixels = task.writeBuf!!,
                            width = width,
                            readRows = task.readRows,
                            interiorStartRow = task.interiorStartRow,
                            interiorRows = task.rows,
                            globalStartRow = task.y,
                            fullImageHeight = height,
                            compiled = compiled,
                            resolutionScale = resolutionScale,
                            cropTransform = cropTransform,
                            quantizationMode = quantizationMode,
                            visionSourceStats = visionSourceStats,
                            depthMap = depthMap,
                            scratchBufA = scratchA,
                            scratchBufB = scratchB,
                            halationRowScratch = halationRow,
                            halationHorizScratch = halationHoriz,
                        )
                    } finally {
                        pool.returnFloatArray(scratchA)
                        pool.returnFloatArray(scratchB)
                        pool.returnFloatArray(halationRow)
                        pool.returnFloatArray(halationHoriz)
                    }
                }

                if (batch.size == 1) {
                    runTask(batch[0])
                } else {
                    coroutineScope {
                        batch.map { t -> async(dispatcher) { runTask(t) } }.awaitAll()
                    }
                }

                for (i in batch.indices) {
                    val t = batch[i]
                    writeStrip(t.y, t.rows, t.writeBuf!!)
                    pool.returnIntArray(t.readBuf)
                    pool.returnIntArray(t.writeBuf)
                    t.readBuf = null
                    t.writeBuf = null
                    onProgress((t.y + t.rows).toFloat() / height.toFloat())
                }
            }
        } finally {
            pool.returnIntArray(futureBuf)
            for (i in batch.indices) {
                pool.returnIntArray(batch[i].readBuf)
                pool.returnIntArray(batch[i].writeBuf)
            }
        }
    }

    private suspend fun processMaskedStripsBatched(
        width: Int,
        height: Int,
        stripHeight: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
        effectiveSpace: WorkingColorSpace,
        subjectMask: SoftMaskBuffer,
        maskHalo: Int,
        applyLensBlur: Boolean,
        depthMap: DepthMapBuffer?,
        visionSourceStats: ReferenceColorStats?,
        quantizationMode: OutputQuantizer.QuantizationMode,
        readStrip: (y: Int, rows: Int, buffer: IntArray) -> Unit,
        writeStrip: (y: Int, rows: Int, buffer: IntArray) -> Unit,
        onProgress: (Float) -> Unit,
        dispatcher: CoroutineDispatcher,
        workerCount: Int,
        pool: StripBufferPool,
    ) {
        val resolutionScale = DetailMath.computeResolutionScale(width, height)
        val hasDownstreamSpatial = compiled.hasSpatialChanges ||
            compiled.hasFinishingEffects ||
            compiled.hasVision ||
            applyLensBlur
        val globalHalo = if (hasDownstreamSpatial) {
            DetailMath.computeTotalHaloRows(compiled.detail, resolutionScale) +
                EffectsMath.computeTotalHaloRows(compiled.effects, resolutionScale) +
                (if (applyLensBlur) OpticalDepthBlurProcessor.computeHaloRows(compiled.lensBlur, resolutionScale) else 0) +
                HarmonixVisionProcessor.computeHaloRows(compiled.vision, resolutionScale)
        } else {
            0
        }
        val totalHalo = maskHalo + globalHalo
        val cropTransform = EffectsMath.computeCropFrameTransform(
            sourceWidth = width,
            sourceHeight = height,
            geometry = GeometryAdjustments.Default,
        )

        val prevRawRows = if (totalHalo > 0) IntArray(width * totalHalo) else IntArray(0)
        var prevCount = 0

        val maskReadBucket = width * (stripHeight + 2 * totalHalo)
        val maskedRegionBucket = width * (stripHeight + 2 * globalHalo)
        val writeBucket = width * stripHeight
        val futureBuf = pool.borrowIntArray(width * (stripHeight + totalHalo))
        val batch = ArrayList<MaskedStripTask>(workerCount)
        var y = 0

        try {
            while (y < height) {
                coroutineContext.ensureActive()
                batch.clear()

                var slot = 0
                while (slot < workerCount && y < height) {
                    val rows = minOf(stripHeight, height - y)
                    val gStart = maxOf(0, y - globalHalo)
                    val gEnd = minOf(height, y + rows + globalHalo)
                    val gRows = gEnd - gStart
                    val mStart = maxOf(0, gStart - maskHalo)
                    val mEnd = minOf(height, gEnd + maskHalo)

                    val maskReadBuf = pool.borrowIntArray(maskReadBucket)
                    val maskedRegionBuf = pool.borrowIntArray(maskedRegionBucket)

                    val topCount = y - mStart
                    if (topCount > 0) {
                        val prevStartRow = prevCount - topCount
                        System.arraycopy(prevRawRows, prevStartRow * width, maskReadBuf, 0, topCount * width)
                    }
                    val futureCount = mEnd - y
                    if (futureCount > 0) {
                        readStrip(y, futureCount, futureBuf)
                        System.arraycopy(futureBuf, 0, maskReadBuf, topCount * width, futureCount * width)
                    }

                    val nextPrevCount = if (totalHalo > 0) minOf(totalHalo, y + rows) else 0
                    if (nextPrevCount > 0) {
                        val snapStart = (y + rows - nextPrevCount) - mStart
                        System.arraycopy(maskReadBuf, snapStart * width, prevRawRows, 0, nextPrevCount * width)
                    }
                    prevCount = nextPrevCount

                    batch += MaskedStripTask(
                        y = y,
                        rows = rows,
                        gStart = gStart,
                        gRows = gRows,
                        maskReadRows = mEnd - mStart,
                        maskInteriorStart = gStart - mStart,
                        maskReadBuf = maskReadBuf,
                        maskedRegionBuf = maskedRegionBuf,
                        writeBuf = if (hasDownstreamSpatial) pool.borrowIntArray(writeBucket) else null,
                    )
                    y += rows
                    slot++
                }

                val runTask: (MaskedStripTask) -> IntArray = { task ->
                    MaskingProcessor.applyToRegion(
                        sourcePixels = task.maskReadBuf!!,
                        destinationPixels = task.maskedRegionBuf!!,
                        width = width,
                        readRows = task.maskReadRows,
                        interiorStartRow = task.maskInteriorStart,
                        interiorRows = task.gRows,
                        globalStartRow = task.gStart,
                        fullImageHeight = height,
                        masking = compiled.masking,
                        subjectMask = subjectMask,
                        workingColorSpace = effectiveSpace,
                    )

                    if (!compiled.hasPointChanges && !hasDownstreamSpatial) {
                        task.maskedRegionBuf!!
                    } else if (!hasDownstreamSpatial) {
                        CpuPixelEditProcessor.processStripInPlaceSync(
                            pixels = task.maskedRegionBuf!!,
                            count = task.rows * width,
                            compiled = compiled,
                            pixelOffset = task.y * width,
                            quantizationMode = quantizationMode,
                        )
                        task.maskedRegionBuf!!
                    } else {
                        val readPixels = width * task.gRows
                        val neededFloats = readPixels * 3
                        val scratchA = pool.borrowFloatArray(neededFloats)
                        val scratchB = pool.borrowFloatArray(neededFloats)
                        val halationRow = if (compiled.vision.hasHalation) pool.borrowFloatArray(width) else null
                        val halationHoriz = if (compiled.vision.hasHalation) pool.borrowFloatArray(readPixels) else null
                        try {
                            CpuPixelEditProcessor.processSpatialRegionSync(
                                sourcePixels = task.maskedRegionBuf!!,
                                destinationPixels = task.writeBuf!!,
                                width = width,
                                readRows = task.gRows,
                                interiorStartRow = task.y - task.gStart,
                                interiorRows = task.rows,
                                globalStartRow = task.y,
                                fullImageHeight = height,
                                compiled = compiled,
                                resolutionScale = resolutionScale,
                                cropTransform = cropTransform,
                                quantizationMode = quantizationMode,
                                visionSourceStats = visionSourceStats,
                                depthMap = depthMap,
                                scratchBufA = scratchA,
                                scratchBufB = scratchB,
                                halationRowScratch = halationRow,
                                halationHorizScratch = halationHoriz,
                            )
                        } finally {
                            pool.returnFloatArray(scratchA)
                            pool.returnFloatArray(scratchB)
                            pool.returnFloatArray(halationRow)
                            pool.returnFloatArray(halationHoriz)
                        }
                        task.writeBuf!!
                    }
                }

                val outputs = if (batch.size == 1) {
                    listOf(runTask(batch[0]))
                } else {
                    coroutineScope {
                        batch.map { t -> async(dispatcher) { runTask(t) } }.awaitAll()
                    }
                }

                for (i in batch.indices) {
                    val t = batch[i]
                    writeStrip(t.y, t.rows, outputs[i])
                    pool.returnIntArray(t.maskReadBuf)
                    pool.returnIntArray(t.maskedRegionBuf)
                    pool.returnIntArray(t.writeBuf)
                    t.maskReadBuf = null
                    t.maskedRegionBuf = null
                    t.writeBuf = null
                    onProgress((t.y + t.rows).toFloat() / height.toFloat())
                }
            }
        } finally {
            pool.returnIntArray(futureBuf)
            for (i in batch.indices) {
                pool.returnIntArray(batch[i].maskReadBuf)
                pool.returnIntArray(batch[i].maskedRegionBuf)
                pool.returnIntArray(batch[i].writeBuf)
            }
        }
    }

    private suspend fun computeStreamingVisionStats(
        width: Int,
        height: Int,
        stripHeight: Int,
        compiled: AdjustmentMath.CompiledAdjustments,
        effectiveSpace: WorkingColorSpace,
        applyMasking: Boolean,
        maskHalo: Int,
        subjectMask: SoftMaskBuffer?,
        readStrip: (y: Int, rows: Int, buffer: IntArray) -> Unit,
        pool: StripBufferPool,
    ): ReferenceColorStats {
        val acc = ReferenceColorMatchAnalyzer.StatsAccumulator()
        if (!applyMasking || subjectMask == null) {
            val stripBuf = pool.borrowIntArray(width * stripHeight)
            try {
                var y = 0
                while (y < height) {
                    coroutineContext.ensureActive()
                    val rows = minOf(stripHeight, height - y)
                    readStrip(y, rows, stripBuf)
                    CpuPixelEditProcessor.accumulatePointProcessedStats(acc, stripBuf, rows * width, compiled)
                    y += rows
                }
            } finally {
                pool.returnIntArray(stripBuf)
            }
            return acc.build()
        }

        val prevRawRows = if (maskHalo > 0) IntArray(width * maskHalo) else IntArray(0)
        var prevCount = 0
        val maskReadBuf = pool.borrowIntArray(width * (stripHeight + 2 * maskHalo))
        val futureBuf = pool.borrowIntArray(width * (stripHeight + maskHalo))
        val maskedOutBuf = pool.borrowIntArray(width * stripHeight)
        try {
            var y = 0
            while (y < height) {
                coroutineContext.ensureActive()
                val rows = minOf(stripHeight, height - y)
                val mStart = maxOf(0, y - maskHalo)
                val mEnd = minOf(height, y + rows + maskHalo)
                val topCount = y - mStart
                if (topCount > 0) {
                    val prevStartRow = prevCount - topCount
                    System.arraycopy(prevRawRows, prevStartRow * width, maskReadBuf, 0, topCount * width)
                }
                val futureCount = mEnd - y
                if (futureCount > 0) {
                    readStrip(y, futureCount, futureBuf)
                    System.arraycopy(futureBuf, 0, maskReadBuf, topCount * width, futureCount * width)
                }
                val nextPrevCount = if (maskHalo > 0) minOf(maskHalo, y + rows) else 0
                if (nextPrevCount > 0) {
                    val snapStart = (y + rows - nextPrevCount) - mStart
                    System.arraycopy(maskReadBuf, snapStart * width, prevRawRows, 0, nextPrevCount * width)
                }
                prevCount = nextPrevCount

                MaskingProcessor.applyToRegion(
                    sourcePixels = maskReadBuf,
                    destinationPixels = maskedOutBuf,
                    width = width,
                    readRows = mEnd - mStart,
                    interiorStartRow = topCount,
                    interiorRows = rows,
                    globalStartRow = y,
                    fullImageHeight = height,
                    masking = compiled.masking,
                    subjectMask = subjectMask,
                    workingColorSpace = effectiveSpace,
                )
                CpuPixelEditProcessor.accumulatePointProcessedStats(acc, maskedOutBuf, rows * width, compiled)
                y += rows
            }
        } finally {
            pool.returnIntArray(maskReadBuf)
            pool.returnIntArray(futureBuf)
            pool.returnIntArray(maskedOutBuf)
        }
        return acc.build()
    }

    private class PointStripTask(
        val y: Int,
        val rows: Int,
        var buffer: IntArray?,
    )

    private class SpatialStripTask(
        val y: Int,
        val rows: Int,
        val readRows: Int,
        val interiorStartRow: Int,
        var readBuf: IntArray?,
        var writeBuf: IntArray?,
    )

    private class MaskedStripTask(
        val y: Int,
        val rows: Int,
        val gStart: Int,
        val gRows: Int,
        val maskReadRows: Int,
        val maskInteriorStart: Int,
        var maskReadBuf: IntArray?,
        var maskedRegionBuf: IntArray?,
        var writeBuf: IntArray?,
    )
}
