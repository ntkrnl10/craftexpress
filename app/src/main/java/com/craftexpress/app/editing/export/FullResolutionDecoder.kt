package com.craftexpress.app.editing.export

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.ColorSpacePolicy
import com.craftexpress.app.editing.color.DynamicRangeType
import com.craftexpress.app.editing.color.MediaFormatDetector
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.face.FaceReshapeBitmapTransformer
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.geometry.GeometryBitmapTransformer
import com.craftexpress.app.editing.geometry.GeometryMath
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.optics.OpticsBitmapTransformer
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.retouch.RetouchBitmapTransformer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

internal data class DecodedExportSource(
    val bitmap: Bitmap,
    val sourceColorSpace: SourceColorSpace,
    val workingColorSpace: WorkingColorSpace,
    val resolvedColorSpace: ExportColorSpace,
    val wasColorConverted: Boolean,
    val dateTakenEpochMs: Long?,
    val sourceWidth: Int = bitmap.width,
    val sourceHeight: Int = bitmap.height,
    val isRawDng: Boolean = false,
    val dynamicRange: DynamicRangeType = DynamicRangeType.SDR_8BIT,
    val sourceGainmap: Any? = null,
)

internal sealed interface FullResolutionDecodeResult {
    data class Success(val source: DecodedExportSource) : FullResolutionDecodeResult
    data class Failure(val error: ExportError, val message: String? = null) : FullResolutionDecodeResult
}

internal class FullResolutionDecoder(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    suspend fun decode(
        uriString: String,
        settings: ExportSettings,
        geometry: GeometryAdjustments = GeometryAdjustments.Default,
        optics: OpticsAdjustments = OpticsAdjustments.Default,
        retouch: RetouchAdjustments = RetouchAdjustments.Default,
        faceReshape: FaceReshapeAdjustments = FaceReshapeAdjustments.Default,
        detectedFaces: List<DetectedFace> = emptyList(),
    ): FullResolutionDecodeResult = withContext(ioDispatcher) {
        val validGeometry = geometry.validated()
        val validOptics = optics.validated()
        val validRetouch = retouch.validated()
        val validFaceReshape = faceReshape.validated()
        val uri = runCatching { uriString.toUri() }.getOrNull()
            ?: return@withContext FullResolutionDecodeResult.Failure(
                error = ExportError.SOURCE_UNREADABLE,
                message = "Invalid source URI",
            )

        val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val displayName = resolveDisplayName(uri)
        val isRawDng = MediaFormatDetector.isDngSource(
            mimeType = mimeType,
            displayName = displayName,
            uriString = uriString,
        )
        if (mimeType != null && !MediaFormatDetector.isSupportedImageSource(
                mimeType = mimeType,
                displayName = displayName,
                uriString = uriString,
            )
        ) {
            return@withContext FullResolutionDecodeResult.Failure(
                error = ExportError.UNSUPPORTED_FORMAT,
                message = "Unsupported MIME type: $mimeType",
            )
        }

        val dateTaken = readDateTaken(uri)

        try {
            val primaryResult = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                decodeWithImageDecoder(
                    uri = uri,
                    settings = settings,
                    geometry = validGeometry,
                    optics = validOptics,
                    retouch = validRetouch,
                    faceReshape = validFaceReshape,
                    detectedFaces = detectedFaces,
                    dateTaken = dateTaken,
                    isRawDng = isRawDng,
                )
            } else {
                decodeWithBitmapFactory(
                    uri = uri,
                    settings = settings,
                    geometry = validGeometry,
                    optics = validOptics,
                    retouch = validRetouch,
                    faceReshape = validFaceReshape,
                    detectedFaces = detectedFaces,
                    dateTaken = dateTaken,
                    isRawDng = isRawDng,
                )
            }
            if (primaryResult is FullResolutionDecodeResult.Failure && isRawDng) {
                decodeLinearDngFallback(
                    uri = uri,
                    settings = settings,
                    geometry = validGeometry,
                    optics = validOptics,
                    retouch = validRetouch,
                    faceReshape = validFaceReshape,
                    detectedFaces = detectedFaces,
                    dateTaken = dateTaken,
                ) ?: primaryResult
            } else {
                primaryResult
            }
        } catch (e: SecurityException) {
            FullResolutionDecodeResult.Failure(ExportError.SOURCE_UNREADABLE, e.message)
        } catch (e: FileNotFoundException) {
            FullResolutionDecodeResult.Failure(ExportError.SOURCE_UNREADABLE, e.message)
        } catch (e: OutOfMemoryError) {
            FullResolutionDecodeResult.Failure(ExportError.OUT_OF_MEMORY, e.message)
        } catch (e: IOException) {
            FullResolutionDecodeResult.Failure(ExportError.DECODE_FAILED, e.message)
        } catch (e: IllegalArgumentException) {
            FullResolutionDecodeResult.Failure(ExportError.DECODE_FAILED, e.message)
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private suspend fun decodeWithImageDecoder(
        uri: Uri,
        settings: ExportSettings,
        geometry: GeometryAdjustments,
        optics: OpticsAdjustments,
        retouch: RetouchAdjustments,
        faceReshape: FaceReshapeAdjustments,
        detectedFaces: List<DetectedFace>,
        dateTaken: Long?,
        isRawDng: Boolean,
    ): FullResolutionDecodeResult {
        var detectedSourceSpace = SourceColorSpace.UNKNOWN
        var rawInfoColorSpace: ColorSpace? = null
        var targetWorkingSpace = WorkingColorSpace.SRGB
        var requiresConversion = false
        var fullSrcW = 0
        var fullSrcH = 0
        var targetOutW = 0
        var targetOutH = 0
        var regionLeft = 0
        var regionTop = 0
        var usedDownscaledDecode = false

        val appliesFaceWarp = faceReshape.hasActiveWarp && detectedFaces.isNotEmpty()
        val maxDngPixels = resolveDngExportPixelBudget()
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val decoded = try {
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired =
                    geometry.isIdentity && optics.isIdentity && retouch.isDefault && !appliesFaceWarp

                rawInfoColorSpace = info.colorSpace
                detectedSourceSpace = AndroidColorSpaceBridge.classify(info.colorSpace)
                val decision = ColorSpacePolicy.resolveExportColorDecision(
                    source = detectedSourceSpace,
                    requested = settings.colorSpace,
                    format = settings.format,
                    apiLevel = Build.VERSION.SDK_INT,
                )
                targetWorkingSpace = when {
                    isRawDng && settings.colorSpace == ExportColorSpace.PRESERVE_SOURCE -> WorkingColorSpace.DISPLAY_P3
                    settings.dynamicRange == ExportDynamicRange.HDR_10BIT -> WorkingColorSpace.DISPLAY_P3
                    else -> decision.targetWorkingColorSpace
                }
                requiresConversion = decision.requiresColorConversion

                decoder.setTargetColorSpace(AndroidColorSpaceBridge.toAndroidColorSpace(targetWorkingSpace))

                fullSrcW = info.size.width
                fullSrcH = info.size.height

                if (geometry.isIdentity) {
                    val resolved = ExportDimensionCalculator.resolveOutputDimensions(
                        sourceWidth = fullSrcW,
                        sourceHeight = fullSrcH,
                        resolution = settings.resolution,
                    )
                    val budgeted = clampDimensionsToPixelBudget(
                        width = resolved.first,
                        height = resolved.second,
                        maxPixels = if (isRawDng) maxDngPixels else Long.MAX_VALUE,
                    )
                    targetOutW = budgeted.first
                    targetOutH = budgeted.second
                    if (targetOutW != fullSrcW || targetOutH != fullSrcH) {
                        decoder.setTargetSize(targetOutW, targetOutH)
                        usedDownscaledDecode = true
                    }
                } else {
                    val (rawCroppedW, rawCroppedH) = GeometryMath.computeOutputDimensions(fullSrcW, fullSrcH, geometry)
                    val croppedW = rawCroppedW.coerceAtLeast(1)
                    val croppedH = rawCroppedH.coerceAtLeast(1)
                    val resolved = ExportDimensionCalculator.resolveOutputDimensions(
                        sourceWidth = croppedW,
                        sourceHeight = croppedH,
                        resolution = settings.resolution,
                    )
                    val budgeted = clampDimensionsToPixelBudget(
                        width = resolved.first,
                        height = resolved.second,
                        maxPixels = if (isRawDng) maxDngPixels else Long.MAX_VALUE,
                    )
                    targetOutW = budgeted.first
                    targetOutH = budgeted.second

                    val exportScale = minOf(
                        1f,
                        max(
                            targetOutW.toFloat() / croppedW.toFloat(),
                            targetOutH.toFloat() / croppedH.toFloat(),
                        ),
                    )
                    if (exportScale < 0.99f || isRawDng) {
                        val scaledSrcW = (fullSrcW * exportScale).roundToInt().coerceAtLeast(1)
                        val scaledSrcH = (fullSrcH * exportScale).roundToInt().coerceAtLeast(1)
                        if (scaledSrcW < fullSrcW || scaledSrcH < fullSrcH) {
                            decoder.setTargetSize(scaledSrcW, scaledSrcH)
                            usedDownscaledDecode = true
                        }
                    } else if (optics.isIdentity && retouch.isDefault && !appliesFaceWarp) {
                        val bounds = GeometryMath.computeSourceBoundingRect(fullSrcW, fullSrcH, geometry, marginPx = 2)
                        if (bounds.left > 0 || bounds.top > 0 || bounds.right < fullSrcW || bounds.bottom < fullSrcH) {
                            decoder.crop = Rect(bounds.left, bounds.top, bounds.right, bounds.bottom)
                            regionLeft = bounds.left
                            regionTop = bounds.top
                        }
                    }
                }
            }
        } catch (e: ImageDecoder.DecodeException) {
            return FullResolutionDecodeResult.Failure(ExportError.UNSUPPORTED_FORMAT, e.message)
        }

        val clonedGainmap = if (!isRawDng && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && decoded.hasGainmap()) {
            UltraHdrGainmapProcessor.cloneGainmap(decoded.gainmap)
        } else {
            null
        }
        val detectedDynamicRange = if (isRawDng) {
            DynamicRangeType.SDR_8BIT
        } else {
            AndroidColorSpaceBridge.detectDynamicRange(
                bitmap = decoded,
                colorSpace = rawInfoColorSpace ?: decoded.colorSpace,
                hasGainmapXmpHeader = clonedGainmap != null,
            )
        }

        val convertedBitmap = AndroidColorSpaceBridge.convertBitmapColorSpaceIfNeeded(
            source = decoded,
            target = targetWorkingSpace,
        )
        if (convertedBitmap !== decoded) {
            decoded.recycle()
        }
        val finalWorkingSpace = AndroidColorSpaceBridge.toWorkingColorSpaceOrDefault(convertedBitmap.colorSpace)
        val wasConverted = requiresConversion || (convertedBitmap !== decoded)

        var activeBitmap: Bitmap = convertedBitmap
        return try {
            if (!retouch.isDefault) {
                val next = RetouchBitmapTransformer.transform(
                    source = activeBitmap,
                    retouch = retouch,
                    workingColorSpace = finalWorkingSpace,
                )
                if (next !== activeBitmap) activeBitmap.recycle()
                activeBitmap = next
            }
            if (appliesFaceWarp) {
                val next = FaceReshapeBitmapTransformer.transform(
                    source = activeBitmap,
                    faceReshape = faceReshape,
                    faces = detectedFaces,
                    workingColorSpace = finalWorkingSpace,
                )
                if (next !== activeBitmap) activeBitmap.recycle()
                activeBitmap = next
            }
            if (!optics.isIdentity) {
                val next = OpticsBitmapTransformer.transformBitmap(
                    source = activeBitmap,
                    optics = optics,
                    workingColorSpace = finalWorkingSpace,
                    dispatcher = computeDispatcher,
                )
                if (next !== activeBitmap) activeBitmap.recycle()
                activeBitmap = next
            }

            val geometryBitmap = if (geometry.isIdentity) {
                val targetScaled = if (activeBitmap.width != targetOutW || activeBitmap.height != targetOutH) {
                    activeBitmap.scale(targetOutW, targetOutH).also { scaled ->
                        if (scaled !== activeBitmap) activeBitmap.recycle()
                    }
                } else {
                    activeBitmap
                }
                activeBitmap = targetScaled
                ensureMutableArgb8888(targetScaled).also { activeBitmap = it }
            } else {
                val matrixSrcW = if (usedDownscaledDecode || !optics.isIdentity || !retouch.isDefault || appliesFaceWarp) activeBitmap.width else fullSrcW
                val matrixSrcH = if (usedDownscaledDecode || !optics.isIdentity || !retouch.isDefault || appliesFaceWarp) activeBitmap.height else fullSrcH
                val transformed = GeometryBitmapTransformer.transformBitmap(
                    source = activeBitmap,
                    fullSourceWidth = matrixSrcW,
                    fullSourceHeight = matrixSrcH,
                    geometry = geometry,
                    outputWidth = targetOutW,
                    outputHeight = targetOutH,
                    workingColorSpace = finalWorkingSpace,
                    sourceRegionLeft = regionLeft,
                    sourceRegionTop = regionTop,
                )
                if (transformed !== activeBitmap) activeBitmap.recycle()
                activeBitmap = transformed
                ensureMutableArgb8888(transformed).also { activeBitmap = it }
            }

            FullResolutionDecodeResult.Success(
                DecodedExportSource(
                    bitmap = geometryBitmap,
                    sourceColorSpace = if (isRawDng && detectedSourceSpace == SourceColorSpace.UNKNOWN) {
                        SourceColorSpace.DISPLAY_P3
                    } else {
                        detectedSourceSpace
                    },
                    workingColorSpace = finalWorkingSpace,
                    resolvedColorSpace = finalWorkingSpace.toExportColorSpace(),
                    wasColorConverted = wasConverted,
                    dateTakenEpochMs = dateTaken,
                    sourceWidth = fullSrcW.coerceAtLeast(1),
                    sourceHeight = fullSrcH.coerceAtLeast(1),
                    isRawDng = isRawDng,
                    dynamicRange = detectedDynamicRange,
                    sourceGainmap = clonedGainmap,
                ),
            )
        } catch (t: Throwable) {
            if (!activeBitmap.isRecycled) activeBitmap.recycle()
            UltraHdrGainmapProcessor.recycleGainmap(clonedGainmap)
            throw t
        }
    }

    private suspend fun decodeWithBitmapFactory(
        uri: Uri,
        settings: ExportSettings,
        geometry: GeometryAdjustments,
        optics: OpticsAdjustments,
        retouch: RetouchAdjustments,
        faceReshape: FaceReshapeAdjustments,
        detectedFaces: List<DetectedFace>,
        dateTaken: Long?,
        isRawDng: Boolean,
    ): FullResolutionDecodeResult {
        val resolver = context.contentResolver
        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOptions)
        } ?: return FullResolutionDecodeResult.Failure(ExportError.SOURCE_UNREADABLE)

        val rawW = boundsOptions.outWidth
        val rawH = boundsOptions.outHeight
        if (rawW <= 0 || rawH <= 0) {
            return FullResolutionDecodeResult.Failure(ExportError.UNSUPPORTED_FORMAT)
        }

        val orientation = readExifOrientation(uri)
        val (orientedW, orientedH) = if (isQuarterTurn(orientation)) {
            rawH to rawW
        } else {
            rawW to rawH
        }

        val (croppedW, croppedH) = if (geometry.isIdentity) {
            orientedW to orientedH
        } else {
            val dims = GeometryMath.computeOutputDimensions(orientedW, orientedH, geometry)
            dims.first.coerceAtLeast(1) to dims.second.coerceAtLeast(1)
        }
        val (targetW, targetH) = ExportDimensionCalculator.resolveOutputDimensions(
            sourceWidth = croppedW,
            sourceHeight = croppedH,
            resolution = settings.resolution,
        )

        val detectedSourceSpace = AndroidColorSpaceBridge.classify(boundsOptions.outColorSpace)
        val decision = ColorSpacePolicy.resolveExportColorDecision(
            source = detectedSourceSpace,
            requested = settings.colorSpace,
            format = settings.format,
            apiLevel = Build.VERSION.SDK_INT,
        )
        val targetWorkingSpace = decision.targetWorkingColorSpace

        val exportScale = minOf(
            1f,
            max(
                targetW.toFloat() / croppedW.toFloat(),
                targetH.toFloat() / croppedH.toFloat(),
            ),
        )
        val sampleSize = computeInSampleSize(
            srcWidth = orientedW,
            srcHeight = orientedH,
            targetWidth = (orientedW * exportScale).roundToInt().coerceAtLeast(1),
            targetHeight = (orientedH * exportScale).roundToInt().coerceAtLeast(1),
        )
        val appliesFaceWarp = faceReshape.hasActiveWarp && detectedFaces.isNotEmpty()
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = geometry.isIdentity && optics.isIdentity && retouch.isDefault && !appliesFaceWarp
            inPreferredColorSpace = AndroidColorSpaceBridge.toAndroidColorSpace(targetWorkingSpace)
        }

        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: return FullResolutionDecodeResult.Failure(ExportError.DECODE_FAILED)

        val oriented = applyExifOrientation(decoded, orientation)
        if (oriented !== decoded) {
            decoded.recycle()
        }

        val convertedBitmap = AndroidColorSpaceBridge.convertBitmapColorSpaceIfNeeded(
            source = oriented,
            target = targetWorkingSpace,
        )
        if (convertedBitmap !== oriented) {
            oriented.recycle()
        }
        val finalWorkingSpace = AndroidColorSpaceBridge.toWorkingColorSpaceOrDefault(convertedBitmap.colorSpace)

        val retouchedBitmap = if (retouch.isDefault) {
            convertedBitmap
        } else {
            RetouchBitmapTransformer.transform(
                source = convertedBitmap,
                retouch = retouch,
                workingColorSpace = finalWorkingSpace,
            ).also { transformed ->
                if (transformed !== convertedBitmap) {
                    convertedBitmap.recycle()
                }
            }
        }

        val faceReshapedBitmap = if (!appliesFaceWarp) {
            retouchedBitmap
        } else {
            FaceReshapeBitmapTransformer.transform(
                source = retouchedBitmap,
                faceReshape = faceReshape,
                faces = detectedFaces,
                workingColorSpace = finalWorkingSpace,
            ).also { transformed ->
                if (transformed !== retouchedBitmap) {
                    retouchedBitmap.recycle()
                }
            }
        }

        val opticsBitmap = if (optics.isIdentity) {
            faceReshapedBitmap
        } else {
            OpticsBitmapTransformer.transformBitmap(
                source = faceReshapedBitmap,
                optics = optics,
                workingColorSpace = finalWorkingSpace,
                dispatcher = computeDispatcher,
            ).also { transformed ->
                if (transformed !== faceReshapedBitmap) {
                    faceReshapedBitmap.recycle()
                }
            }
        }

        val finalBitmap = if (geometry.isIdentity) {
            val resized = if (opticsBitmap.width != targetW || opticsBitmap.height != targetH) {
                opticsBitmap.scale(targetW, targetH).also {
                    opticsBitmap.recycle()
                }
            } else {
                opticsBitmap
            }
            ensureMutableArgb8888(resized)
        } else {
            val transformed = GeometryBitmapTransformer.transformBitmap(
                source = opticsBitmap,
                fullSourceWidth = opticsBitmap.width,
                fullSourceHeight = opticsBitmap.height,
                geometry = geometry,
                outputWidth = targetW,
                outputHeight = targetH,
                workingColorSpace = finalWorkingSpace,
            )
            if (transformed !== opticsBitmap) {
                opticsBitmap.recycle()
            }
            ensureMutableArgb8888(transformed)
        }

        return FullResolutionDecodeResult.Success(
            DecodedExportSource(
                bitmap = finalBitmap,
                sourceColorSpace = detectedSourceSpace,
                workingColorSpace = finalWorkingSpace,
                resolvedColorSpace = finalWorkingSpace.toExportColorSpace(),
                wasColorConverted = decision.requiresColorConversion || (convertedBitmap !== oriented),
                dateTakenEpochMs = dateTaken,
                sourceWidth = orientedW,
                sourceHeight = orientedH,
                isRawDng = isRawDng,
                dynamicRange = DynamicRangeType.SDR_8BIT,
                sourceGainmap = null,
            ),
        )
    }

    private fun resolveDngExportPixelBudget(): Long {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = activityManager?.isLowRamDevice == true
        return if (isLowRam) 12_000_000L else 16_000_000L
    }

    private suspend fun decodeLinearDngFallback(
        uri: Uri,
        settings: ExportSettings,
        geometry: GeometryAdjustments,
        optics: OpticsAdjustments,
        retouch: RetouchAdjustments,
        faceReshape: FaceReshapeAdjustments,
        detectedFaces: List<DetectedFace>,
        dateTaken: Long?,
    ): FullResolutionDecodeResult? {
        val header = context.contentResolver.openInputStream(uri)?.use { LinearDngWriter.readHeader(it) }
            ?: return null
        val srcW = header.width
        val srcH = header.height
        val (croppedW, croppedH) = if (geometry.isIdentity) {
            srcW to srcH
        } else {
            val dims = GeometryMath.computeOutputDimensions(srcW, srcH, geometry)
            dims.first.coerceAtLeast(1) to dims.second.coerceAtLeast(1)
        }
        val resolved = ExportDimensionCalculator.resolveOutputDimensions(
            sourceWidth = croppedW,
            sourceHeight = croppedH,
            resolution = settings.resolution,
        )
        val budgetedOut = clampDimensionsToPixelBudget(
            width = resolved.first,
            height = resolved.second,
            maxPixels = resolveDngExportPixelBudget(),
        )
        val targetOutW = budgetedOut.first
        val targetOutH = budgetedOut.second
        val maxDecodeEdge = max(srcW, srcH).coerceAtMost(
            max(targetOutW, targetOutH).coerceAtLeast(2048),
        )
        val decodedDng = LinearDngWriter.decodeToArgb(
            openStream = { context.contentResolver.openInputStream(uri) },
            maxEdgePx = maxDecodeEdge,
        ) ?: return null

        val rawSourceSpace = when (decodedDng.workingColorSpace) {
            WorkingColorSpace.DISPLAY_P3 -> SourceColorSpace.DISPLAY_P3
            WorkingColorSpace.SRGB -> SourceColorSpace.SRGB
        }
        val decision = ColorSpacePolicy.resolveExportColorDecision(
            source = rawSourceSpace,
            requested = settings.colorSpace,
            format = settings.format,
            apiLevel = Build.VERSION.SDK_INT,
        )
        val targetWorkingSpace = if (settings.colorSpace == ExportColorSpace.PRESERVE_SOURCE) {
            decodedDng.workingColorSpace
        } else {
            decision.targetWorkingColorSpace
        }

        val initialBitmap = AndroidColorSpaceBridge.createTaggedBitmap(
            width = decodedDng.width,
            height = decodedDng.height,
            workingColorSpace = decodedDng.workingColorSpace,
        )
        AndroidColorSpaceBridge.writeNativeArgbPixels(initialBitmap, decodedDng.argbPixels)

        var activeBitmap = AndroidColorSpaceBridge.convertBitmapColorSpaceIfNeeded(
            source = initialBitmap,
            target = targetWorkingSpace,
        )
        if (activeBitmap !== initialBitmap) initialBitmap.recycle()

        val finalWorkingSpace = AndroidColorSpaceBridge.toWorkingColorSpaceOrDefault(activeBitmap.colorSpace)
        val appliesFaceWarp = faceReshape.hasActiveWarp && detectedFaces.isNotEmpty()
        return try {
            if (!retouch.isDefault) {
                val next = RetouchBitmapTransformer.transform(activeBitmap, retouch, finalWorkingSpace)
                if (next !== activeBitmap) activeBitmap.recycle()
                activeBitmap = next
            }
            if (appliesFaceWarp) {
                val next = FaceReshapeBitmapTransformer.transform(activeBitmap, faceReshape, detectedFaces, finalWorkingSpace)
                if (next !== activeBitmap) activeBitmap.recycle()
                activeBitmap = next
            }
            if (!optics.isIdentity) {
                val next = OpticsBitmapTransformer.transformBitmap(activeBitmap, optics, finalWorkingSpace, computeDispatcher)
                if (next !== activeBitmap) activeBitmap.recycle()
                activeBitmap = next
            }
            val finalBitmap = if (geometry.isIdentity) {
                val scaled = if (activeBitmap.width != targetOutW || activeBitmap.height != targetOutH) {
                    activeBitmap.scale(targetOutW, targetOutH).also {
                        if (it !== activeBitmap) activeBitmap.recycle()
                    }
                } else {
                    activeBitmap
                }
                activeBitmap = scaled
                ensureMutableArgb8888(scaled).also { activeBitmap = it }
            } else {
                val transformed = GeometryBitmapTransformer.transformBitmap(
                    source = activeBitmap,
                    fullSourceWidth = activeBitmap.width,
                    fullSourceHeight = activeBitmap.height,
                    geometry = geometry,
                    outputWidth = targetOutW,
                    outputHeight = targetOutH,
                    workingColorSpace = finalWorkingSpace,
                )
                if (transformed !== activeBitmap) activeBitmap.recycle()
                activeBitmap = transformed
                ensureMutableArgb8888(transformed).also { activeBitmap = it }
            }
            FullResolutionDecodeResult.Success(
                DecodedExportSource(
                    bitmap = finalBitmap,
                    sourceColorSpace = rawSourceSpace,
                    workingColorSpace = finalWorkingSpace,
                    resolvedColorSpace = finalWorkingSpace.toExportColorSpace(),
                    wasColorConverted = finalWorkingSpace != decodedDng.workingColorSpace,
                    dateTakenEpochMs = dateTaken,
                    sourceWidth = srcW,
                    sourceHeight = srcH,
                    isRawDng = true,
                    dynamicRange = DynamicRangeType.SDR_8BIT,
                    sourceGainmap = null,
                ),
            )
        } catch (t: Throwable) {
            if (!activeBitmap.isRecycled) activeBitmap.recycle()
            throw t
        }
    }

    private fun clampDimensionsToPixelBudget(
        width: Int,
        height: Int,
        maxPixels: Long,
    ): Pair<Int, Int> {
        val pixels = width.toLong() * height.toLong()
        if (pixels <= maxPixels || maxPixels <= 0L) return width to height
        val scale = kotlin.math.sqrt(maxPixels.toDouble() / pixels.toDouble())
        val outW = (width * scale).roundToInt().coerceAtLeast(1)
        val outH = (height * scale).roundToInt().coerceAtLeast(1)
        return outW to outH
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) {
                        cursor.getString(idx)
                    } else {
                        null
                    }
                }
        }.getOrNull()
    }

    private fun ensureMutableArgb8888(bitmap: Bitmap): Bitmap {
        if (bitmap.config == Bitmap.Config.ARGB_8888 && bitmap.isMutable) {
            return bitmap
        }
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IOException("Unable to prepare mutable ARGB_8888 bitmap")
        if (copy !== bitmap) {
            bitmap.recycle()
        }
        return copy
    }

    private fun computeInSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): Int {
        var sampleSize = 1
        while (srcWidth / (sampleSize * 2) >= targetWidth &&
            srcHeight / (sampleSize * 2) >= targetHeight
        ) {
            sampleSize *= 2
        }
        return sampleSize
    }

    private fun readExifOrientation(uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun readDateTaken(uri: Uri): Long? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                    ?: return@use null
                SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(raw.trim())?.time
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun isQuarterTurn(orientation: Int): Boolean =
        orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
}
