package com.craftexpress.app.editing.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Build
import androidx.core.net.toUri
import com.craftexpress.app.data.AndroidPhotoMetadataReader
import com.craftexpress.app.data.PhotoMetadataReader
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.editing.ai.ColorGuidedInteractiveMaskEngine
import com.craftexpress.app.editing.ai.InteractiveObjectMaskEngine
import com.craftexpress.app.editing.ai.SaliencySubjectMaskEngine
import com.craftexpress.app.editing.ai.SubjectMaskEngine
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.ColorSpacePolicy
import com.craftexpress.app.editing.color.MediaFormatDetector
import com.craftexpress.app.editing.depth.DepthEstimationEngine
import com.craftexpress.app.editing.depth.DepthMapBuffer
import com.craftexpress.app.editing.depth.HeuristicDepthEstimationEngine
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.face.FaceDetectionResult
import com.craftexpress.app.editing.face.FaceLandmarkEngine
import com.craftexpress.app.editing.face.NoOpFaceLandmarkEngine
import com.craftexpress.app.editing.frame.ExifFrameFormatter
import com.craftexpress.app.editing.frame.PhotoFrameRenderer
import com.craftexpress.app.editing.watermark.WatermarkLogoCache
import com.craftexpress.app.editing.watermark.WatermarkMode
import com.craftexpress.app.editing.watermark.WatermarkRenderer
import com.craftexpress.app.editing.masking.MaskCompositionEngine
import com.craftexpress.app.editing.masking.MaskSourceMode
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.pipeline.ImageLoadResult
import com.craftexpress.app.editing.pipeline.SourceImageDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

interface ExportPipeline {
    suspend fun export(
        sourceUri: String,
        sourceDisplayName: String,
        adjustments: EditAdjustments,
        settings: ExportSettings,
        onProgress: (ExportProgress) -> Unit = {},
    ): ExportOutcome
}

class PhotoExportEngine(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val subjectMaskEngine: SubjectMaskEngine = SaliencySubjectMaskEngine(),
    private val interactiveObjectMaskEngine: InteractiveObjectMaskEngine = ColorGuidedInteractiveMaskEngine(),
    private val faceLandmarkEngine: FaceLandmarkEngine = NoOpFaceLandmarkEngine(),
    private val depthEstimationEngine: DepthEstimationEngine = HeuristicDepthEstimationEngine(subjectMaskEngine),
    private val metadataReader: PhotoMetadataReader = AndroidPhotoMetadataReader(context, ioDispatcher),
) : ExportPipeline {

    private val decoder = FullResolutionDecoder(context, ioDispatcher, computeDispatcher)
    private val maskPreviewDecoder = SourceImageDecoder(context, ioDispatcher)
    private val mediaStoreWriter = ExportMediaStoreWriter(context)

    override suspend fun export(
        sourceUri: String,
        sourceDisplayName: String,
        adjustments: EditAdjustments,
        settings: ExportSettings,
        onProgress: (ExportProgress) -> Unit,
    ): ExportOutcome {
        val validatedSettings = settings.validated()
        val validatedAdjustments = adjustments.validated()
        onProgress(ExportProgress(ExportStage.DECODING, 0.05f))

        val needsFaceDetection = validatedAdjustments.hasFaceReshapeChanges ||
            (validatedAdjustments.hasMaskingChanges &&
                validatedAdjustments.masking.sourceMode == MaskSourceMode.FACE_SKIN)
        val detectedFaces = if (needsFaceDetection) {
            detectExportFaces(sourceUri)
        } else {
            emptyList()
        }

        val decoded = when (
            val decodeResult = decoder.decode(
                uriString = sourceUri,
                settings = validatedSettings,
                geometry = validatedAdjustments.geometry,
                optics = validatedAdjustments.optics,
                retouch = validatedAdjustments.retouch,
                faceReshape = validatedAdjustments.faceReshape,
                detectedFaces = detectedFaces,
            )
        ) {
            is FullResolutionDecodeResult.Failure ->
                return ExportOutcome.Failure(decodeResult.error, decodeResult.message)
            is FullResolutionDecodeResult.Success -> decodeResult.source
        }

        val bitmap = decoded.bitmap
        val outWidth = bitmap.width
        val outHeight = bitmap.height
        val colorDecision = ColorSpacePolicy.resolveExportColorDecision(
            source = decoded.sourceColorSpace,
            requested = validatedSettings.colorSpace,
            format = validatedSettings.format,
            apiLevel = Build.VERSION.SDK_INT,
        )
        val isDngExport = validatedSettings.format == ExportFormat.DNG
        val wants10BitHdr = !isDngExport &&
            validatedSettings.dynamicRange == ExportDynamicRange.HDR_10BIT &&
            Hdr10BitHeicEncoder.is10BitHeicSupported()
        val wantsUltraHdr = !isDngExport &&
            validatedSettings.dynamicRange == ExportDynamicRange.ULTRA_HDR &&
            UltraHdrGainmapProcessor.isSupported()
        var actualDynamicRange = when {
            wants10BitHdr -> ExportDynamicRange.HDR_10BIT
            wantsUltraHdr -> ExportDynamicRange.ULTRA_HDR
            else -> ExportDynamicRange.SDR_8BIT
        }
        var overrideExtension = if (wants10BitHdr) "heic" else null
        var overrideMimeType = when {
            wants10BitHdr -> "image/heic"
            isDngExport -> ExportFormat.DNG.mimeType
            else -> null
        }

        val tempDir = File(context.cacheDir, TEMP_EXPORT_DIR).apply { mkdirs() }
        var fileName = ExportFileNameGenerator.generate(
            sourceDisplayName = sourceDisplayName,
            format = validatedSettings.format,
            overrideExtension = overrideExtension,
        )
        var tempFile = File(tempDir, fileName)
        var ultraHdrBackup: File? = null

        var finalBitmap = bitmap
        return try {
            val outputSubjectMask = if (validatedAdjustments.hasMaskingChanges) {
                resolveOutputSubjectMask(
                    sourceUri = sourceUri,
                    adjustments = validatedAdjustments,
                    detectedFaces = detectedFaces,
                    outputWidth = outWidth,
                    outputHeight = outHeight,
                )
            } else {
                null
            }
            val outputDepthMap = if (validatedAdjustments.hasLensBlurChanges) {
                resolveOutputDepthMap(
                    sourceUri = sourceUri,
                    adjustments = validatedAdjustments,
                    outputWidth = outWidth,
                    outputHeight = outHeight,
                )
            } else {
                null
            }
            AndroidColorSpaceBridge.withNativePixelAccess(bitmap) {
                StripPixelEditProcessor.processPixelsByStrips(
                    width = outWidth,
                    height = outHeight,
                    adjustments = validatedAdjustments
                        .resetOptics()
                        .resetRetouch()
                        .resetFaceReshape()
                        .withoutOverlays(),
                    workingColorSpace = decoded.workingColorSpace,
                    readStrip = { y, rows, buffer ->
                        bitmap.getPixels(buffer, 0, outWidth, 0, y, outWidth, rows)
                    },
                    writeStrip = { y, rows, buffer ->
                        bitmap.setPixels(buffer, 0, outWidth, 0, y, outWidth, rows)
                    },
                    onProgress = { stripProgress ->
                        val scaled = 0.10f + stripProgress * 0.70f
                        onProgress(ExportProgress(ExportStage.PROCESSING, scaled))
                    },
                    dispatcher = computeDispatcher,
                    subjectMask = outputSubjectMask,
                    depthMap = outputDepthMap,
                )
            }

            if (validatedAdjustments.hasWatermarkChanges) {
                val logoBitmap = if (validatedAdjustments.watermark.mode == WatermarkMode.LOGO) {
                    withContext(ioDispatcher) {
                        WatermarkLogoCache.loadExportBitmap(validatedAdjustments.watermark.logoPath)
                    }
                } else {
                    null
                }
                try {
                    withContext(computeDispatcher) {
                        WatermarkRenderer.drawOntoBitmap(
                            target = finalBitmap,
                            watermark = validatedAdjustments.watermark,
                            logoBitmap = logoBitmap,
                        )
                    }
                } finally {
                    if (logoBitmap != null && !logoBitmap.isRecycled) {
                        logoBitmap.recycle()
                    }
                }
            }

            if (validatedAdjustments.hasFrameChanges) {
                val exifDetails = if (validatedAdjustments.frame.showMetadata) {
                    runCatching {
                        metadataReader.readExifDetails(
                            LibraryPhoto(
                                id = sourceUri,
                                uri = sourceUri,
                                displayName = sourceDisplayName,
                                mimeType = null,
                                width = outWidth,
                                height = outHeight,
                                sizeBytes = null,
                                dateTakenEpochMs = decoded.dateTakenEpochMs,
                                dateAddedEpochMs = 0L,
                            ),
                        )
                    }.getOrNull()
                } else {
                    null
                }
                val caption = ExifFrameFormatter.format(exifDetails)
                val framed = withContext(computeDispatcher) {
                    PhotoFrameRenderer.renderFramedBitmap(
                        source = finalBitmap,
                        frame = validatedAdjustments.frame,
                        caption = caption,
                        workingColorSpace = decoded.workingColorSpace,
                    )
                }
                if (framed !== finalBitmap && !finalBitmap.isRecycled) {
                    finalBitmap.recycle()
                }
                finalBitmap = framed
            }

            val finalWidth = finalBitmap.width
            val finalHeight = finalBitmap.height
            val parsedUri = sourceUri.toUri()

            onProgress(ExportProgress(ExportStage.ENCODING, 0.82f))
            var used10BitHeic = false
            var dngMetadata = LinearDngMetadata()
            if (isDngExport) {
                dngMetadata = withContext(ioDispatcher) {
                    ExportExifMetadataWriter.readBasicDngCameraMetadata(
                        context = context,
                        sourceUri = parsedUri,
                        settings = validatedSettings,
                    )
                }
                withContext(ioDispatcher) {
                    AndroidColorSpaceBridge.withNativePixelAccess(finalBitmap) {
                        tempFile.outputStream().buffered().use { out ->
                            LinearDngWriter.writeFromArgbStrips(
                                output = out,
                                width = finalWidth,
                                height = finalHeight,
                                workingColorSpace = decoded.workingColorSpace,
                                metadata = dngMetadata,
                                readArgbStrip = { startY, rowCount, outArgb ->
                                    finalBitmap.getPixels(outArgb, 0, finalWidth, 0, startY, finalWidth, rowCount)
                                },
                            )
                        }
                    }
                }
            } else if (wants10BitHdr && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                used10BitHeic = withContext(ioDispatcher) {
                    Hdr10BitHeicEncoder.encodeTo10BitHeicFile(
                        bitmap = finalBitmap,
                        destinationFile = tempFile,
                        qualityPercent = validatedSettings.quality,
                    )
                }
                if (!used10BitHeic) {
                    tempFile.delete()
                    overrideExtension = null
                    overrideMimeType = null
                    actualDynamicRange = ExportDynamicRange.SDR_8BIT
                    fileName = ExportFileNameGenerator.generate(sourceDisplayName, validatedSettings.format)
                    tempFile = File(tempDir, fileName)
                    encodeBitmapToTempFile(finalBitmap, tempFile, validatedSettings)
                }
            } else {
                var gainmapAttached = false
                if (wantsUltraHdr) {
                    val hdrLift = (1f + validatedAdjustments.whites * 0.002f - validatedAdjustments.highlights * 0.0015f)
                        .coerceIn(0.6f, 1.4f)
                    gainmapAttached = UltraHdrGainmapProcessor.attachGainmapToExportBitmap(
                        exportedSdrBitmap = finalBitmap,
                        sourceGainmap = if (validatedAdjustments.hasFrameChanges) null else decoded.sourceGainmap,
                        sourceWidth = decoded.sourceWidth,
                        sourceHeight = decoded.sourceHeight,
                        geometry = validatedAdjustments.geometry,
                        hdrIntensity = hdrLift,
                    )
                    if (!gainmapAttached) {
                        actualDynamicRange = ExportDynamicRange.SDR_8BIT
                    }
                }
                encodeBitmapToTempFile(finalBitmap, tempFile, validatedSettings)
                if (gainmapAttached) {
                    ultraHdrBackup = File(tempDir, "${fileName}.uhdr.bak").also { bak ->
                        tempFile.copyTo(bak, overwrite = true)
                    }
                }
            }

            // Reclaim full-resolution pixel memory before EXIF and MediaStore I/O.
            if (!finalBitmap.isRecycled) {
                finalBitmap.recycle()
            }

            onProgress(ExportProgress(ExportStage.WRITING_METADATA, 0.90f))
            val metadataPreserved = if (used10BitHeic) {
                false
            } else if (isDngExport) {
                validatedSettings.includeMetadata
            } else {
                withContext(ioDispatcher) {
                    var ok = ExportExifMetadataWriter.writeMetadata(
                        context = context,
                        sourceUri = parsedUri,
                        targetFile = tempFile,
                        width = finalWidth,
                        height = finalHeight,
                        settings = validatedSettings,
                        outputWorkingColorSpace = decoded.workingColorSpace,
                    )
                    val bak = ultraHdrBackup
                    if (bak != null && !verifyJpegRetainsGainmap(tempFile)) {
                        bak.copyTo(tempFile, overwrite = true)
                        ok = false
                    }
                    ok
                }
            }

            onProgress(ExportProgress(ExportStage.SAVING, 0.95f))
            val externalResultUri = if (validatedSettings.createExternalResultUri) {
                withContext(ioDispatcher) {
                    mediaStoreWriter.createExternalResultUri(tempFile, fileName).toString()
                }
            } else {
                null
            }
            val exportedUri = withContext(ioDispatcher) {
                mediaStoreWriter.save(
                    sourceFile = tempFile,
                    displayName = fileName,
                    format = validatedSettings.format,
                    dateTakenEpochMs = decoded.dateTakenEpochMs,
                    mimeTypeOverride = overrideMimeType,
                )
            }

            val exportedSize = tempFile.length().coerceAtLeast(0L)
            onProgress(ExportProgress(ExportStage.SAVING, 1.0f))

            ExportOutcome.Success(
                ExportResult(
                    exportedUri = exportedUri.toString(),
                    displayName = fileName,
                    format = validatedSettings.format,
                    width = finalWidth,
                    height = finalHeight,
                    sizeBytes = exportedSize,
                    outputColorSpace = decoded.resolvedColorSpace,
                    metadataPreserved = metadataPreserved && validatedSettings.includeMetadata,
                    locationIncluded = !isDngExport &&
                        metadataPreserved &&
                        validatedSettings.includeMetadata &&
                        validatedSettings.includeLocationMetadata,
                    dateTakenEpochMs = decoded.dateTakenEpochMs,
                    sourceColorSpace = decoded.sourceColorSpace,
                    wasColorConverted = decoded.wasColorConverted,
                    hasIccEmbeddingCaveat = colorDecision.hasWebpLegacyIccCaveat && !used10BitHeic,
                    dynamicRange = actualDynamicRange,
                    externalResultUri = externalResultUri,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            ExportOutcome.Failure(ExportError.OUT_OF_MEMORY, e.message)
        } catch (e: IOException) {
            ExportOutcome.Failure(ExportError.STORAGE_FAILED, e.message)
        } catch (e: SecurityException) {
            ExportOutcome.Failure(ExportError.STORAGE_FAILED, e.message)
        } catch (e: Exception) {
            ExportOutcome.Failure(ExportError.ENCODE_FAILED, e.message)
        } finally {
            if (!finalBitmap.isRecycled) {
                finalBitmap.recycle()
            }
            if (!bitmap.isRecycled && bitmap !== finalBitmap) {
                bitmap.recycle()
            }
            UltraHdrGainmapProcessor.recycleGainmap(decoded.sourceGainmap)
            ultraHdrBackup?.delete()
            tempFile.delete()
        }
    }

    private suspend fun detectExportFaces(sourceUri: String): List<DetectedFace> {
        val loaded = maskPreviewDecoder.decodeWorkingImage(sourceUri, FACE_DETECTION_MAX_EDGE_PX)
        val working = (loaded as? ImageLoadResult.Success)?.image ?: return emptyList()
        val previewBitmap = working.bitmap
        return try {
            when (val res = faceLandmarkEngine.detectFaces(previewBitmap)) {
                is FaceDetectionResult.Success -> res.faces
                is FaceDetectionResult.Unavailable -> emptyList()
            }
        } finally {
            if (!previewBitmap.isRecycled) {
                previewBitmap.recycle()
            }
        }
    }

    private suspend fun resolveOutputSubjectMask(
        sourceUri: String,
        adjustments: EditAdjustments,
        detectedFaces: List<DetectedFace>,
        outputWidth: Int,
        outputHeight: Int,
    ): SoftMaskBuffer? {
        val loaded = maskPreviewDecoder.decodeWorkingImage(sourceUri, SoftMaskBuffer.MAX_EDGE_PX)
        val working = (loaded as? ImageLoadResult.Success)?.image ?: return null
        val previewBitmap = working.bitmap
        return try {
            val composed = MaskCompositionEngine.composeMask(
                previewBitmap = previewBitmap,
                masking = adjustments.masking,
                subjectMaskEngine = subjectMaskEngine,
                interactiveObjectMaskEngine = interactiveObjectMaskEngine,
                faceLandmarkEngine = faceLandmarkEngine,
                selectedFaceIndex = adjustments.faceReshape.faceIndex,
                cachedFaces = detectedFaces.takeIf { it.isNotEmpty() },
            )
            composed.mask.transformWithGeometry(
                fullSourceWidth = working.sourceWidth,
                fullSourceHeight = working.sourceHeight,
                geometry = adjustments.geometry,
                outputWidth = outputWidth,
                outputHeight = outputHeight,
            )
        } finally {
            if (!previewBitmap.isRecycled) {
                previewBitmap.recycle()
            }
        }
    }

    private suspend fun resolveOutputDepthMap(
        sourceUri: String,
        adjustments: EditAdjustments,
        outputWidth: Int,
        outputHeight: Int,
    ): DepthMapBuffer? {
        val loaded = maskPreviewDecoder.decodeWorkingImage(sourceUri, DepthMapBuffer.MAX_EDGE_PX)
        val working = (loaded as? ImageLoadResult.Success)?.image ?: return null
        val previewBitmap = working.bitmap
        return try {
            val estimated = depthEstimationEngine.estimateDepth(previewBitmap).depthMap
            estimated.transformWithGeometry(
                fullSourceWidth = working.sourceWidth,
                fullSourceHeight = working.sourceHeight,
                geometry = adjustments.geometry,
                outputWidth = outputWidth,
                outputHeight = outputHeight,
            )
        } finally {
            if (!previewBitmap.isRecycled) {
                previewBitmap.recycle()
            }
        }
    }

    private suspend fun encodeBitmapToTempFile(
        bitmap: Bitmap,
        targetFile: File,
        settings: ExportSettings,
    ) = withContext(ioDispatcher) {
        val compressFormat = resolveCompressFormat(settings)
        val quality = if (settings.format.supportsQuality) settings.quality else 100
        val ok = targetFile.outputStream().buffered().use { out ->
            bitmap.compress(compressFormat, quality, out)
        }
        if (!ok) {
            throw IOException("Bitmap compression failed for format ${settings.format}")
        }
    }

    private fun verifyJpegRetainsGainmap(file: File): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return runCatching {
            val headerBytes = ByteArray(minOf(file.length(), 64L * 1024L).toInt())
            val readLen = file.inputStream().use { it.read(headerBytes) }
            if (readLen <= 0 || !MediaFormatDetector.containsGainmapXmpHeader(headerBytes, readLen)) {
                return@runCatching false
            }
            val source = ImageDecoder.createSource(file)
            val probe = ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(16, 16)
            }
            val hasGm = probe.hasGainmap()
            probe.recycle()
            hasGm
        }.getOrDefault(false)
    }

    private fun resolveCompressFormat(settings: ExportSettings): Bitmap.CompressFormat {
        return when (settings.format) {
            ExportFormat.JPEG -> Bitmap.CompressFormat.JPEG
            ExportFormat.PNG -> Bitmap.CompressFormat.PNG
            ExportFormat.WEBP -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    if (settings.quality == ExportSettings.MAX_QUALITY) {
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    } else {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    }
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
            }
            ExportFormat.DNG -> Bitmap.CompressFormat.PNG
        }
    }

    private companion object {
        const val TEMP_EXPORT_DIR = "export_tmp"
        const val FACE_DETECTION_MAX_EDGE_PX = 768
    }
}
