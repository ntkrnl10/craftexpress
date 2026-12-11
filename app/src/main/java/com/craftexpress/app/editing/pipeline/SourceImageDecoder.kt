package com.craftexpress.app.editing.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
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
import com.craftexpress.app.editing.export.LinearDngWriter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

class SourceImageDecoder(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun decodeWorkingImage(
        uriString: String,
        maxEdgePx: Int = DEFAULT_MAX_EDGE_PX,
    ): ImageLoadResult = withContext(ioDispatcher) {
        require(maxEdgePx > 0) { "maxEdgePx must be positive" }
        val uri = runCatching { uriString.toUri() }.getOrNull()
            ?: return@withContext ImageLoadResult.Failure(
                error = ImageProcessingError.SOURCE_UNREADABLE,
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
            return@withContext ImageLoadResult.Failure(
                error = ImageProcessingError.UNSUPPORTED_FORMAT,
                message = "Unsupported MIME type: $mimeType",
            )
        }

        try {
            val primaryResult = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                decodeWithImageDecoder(uri, maxEdgePx, isRawDng)
            } else {
                decodeWithBitmapFactory(uri, maxEdgePx, isRawDng)
            }
            if (primaryResult is ImageLoadResult.Failure && isRawDng) {
                decodeLinearDngFallback(uri, maxEdgePx) ?: primaryResult
            } else {
                primaryResult
            }
        } catch (e: SecurityException) {
            ImageLoadResult.Failure(ImageProcessingError.SOURCE_UNREADABLE, e.message)
        } catch (e: FileNotFoundException) {
            ImageLoadResult.Failure(ImageProcessingError.SOURCE_UNREADABLE, e.message)
        } catch (e: OutOfMemoryError) {
            ImageLoadResult.Failure(ImageProcessingError.OUT_OF_MEMORY, e.message)
        } catch (e: IOException) {
            ImageLoadResult.Failure(ImageProcessingError.DECODE_FAILED, e.message)
        } catch (e: IllegalArgumentException) {
            ImageLoadResult.Failure(ImageProcessingError.DECODE_FAILED, e.message)
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeWithImageDecoder(
        uri: Uri,
        maxEdgePx: Int,
        isRawDng: Boolean,
    ): ImageLoadResult {
        var sourceWidth = 0
        var sourceHeight = 0
        var detectedSourceSpace = SourceColorSpace.UNKNOWN
        var rawInfoColorSpace: ColorSpace? = null
        var targetWorkingSpace = WorkingColorSpace.SRGB

        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val decoded = try {
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false

                rawInfoColorSpace = info.colorSpace
                detectedSourceSpace = AndroidColorSpaceBridge.classify(info.colorSpace)
                targetWorkingSpace = if (isRawDng) {
                    WorkingColorSpace.DISPLAY_P3
                } else {
                    ColorSpacePolicy.resolveWorkingColorSpace(detectedSourceSpace)
                }
                decoder.setTargetColorSpace(AndroidColorSpaceBridge.toAndroidColorSpace(targetWorkingSpace))

                sourceWidth = info.size.width
                sourceHeight = info.size.height

                val targetSize = computeTargetSize(sourceWidth, sourceHeight, maxEdgePx)
                if (targetSize.first != sourceWidth || targetSize.second != sourceHeight) {
                    decoder.setTargetSize(targetSize.first, targetSize.second)
                }
            }
        } catch (e: ImageDecoder.DecodeException) {
            return ImageLoadResult.Failure(ImageProcessingError.UNSUPPORTED_FORMAT, e.message)
        }

        val capturedGainmap = extractGainmapSafely(decoded)
        val hasGainmapHeader = !isRawDng && capturedGainmap == null && hasGainmapXmpHeader(uri)
        val detectedDynamicRange = if (isRawDng) {
            DynamicRangeType.SDR_8BIT
        } else {
            AndroidColorSpaceBridge.detectDynamicRange(
                bitmap = decoded,
                colorSpace = rawInfoColorSpace ?: decoded.colorSpace,
                hasGainmapXmpHeader = hasGainmapHeader,
            )
        }

        val normalized = normalizeDecodedWorkingBitmap(decoded, targetWorkingSpace)
        val actualWorkingSpace = AndroidColorSpaceBridge.toWorkingColorSpaceOrDefault(normalized.colorSpace)
        return ImageLoadResult.Success(
            WorkingImage(
                bitmap = normalized,
                sourceWidth = if (sourceWidth > 0) sourceWidth else normalized.width,
                sourceHeight = if (sourceHeight > 0) sourceHeight else normalized.height,
                sourceColorSpace = if (isRawDng && detectedSourceSpace == SourceColorSpace.UNKNOWN) {
                    SourceColorSpace.DISPLAY_P3
                } else {
                    detectedSourceSpace
                },
                workingColorSpace = actualWorkingSpace,
                isRawDng = isRawDng,
                dynamicRange = detectedDynamicRange,
                sourceGainmap = capturedGainmap,
            ),
        )
    }

    private fun decodeWithBitmapFactory(
        uri: Uri,
        maxEdgePx: Int,
        isRawDng: Boolean,
    ): ImageLoadResult {
        val resolver = context.contentResolver
        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOptions)
        } ?: return ImageLoadResult.Failure(ImageProcessingError.SOURCE_UNREADABLE)

        val rawWidth = boundsOptions.outWidth
        val rawHeight = boundsOptions.outHeight
        if (rawWidth <= 0 || rawHeight <= 0) {
            return ImageLoadResult.Failure(ImageProcessingError.UNSUPPORTED_FORMAT)
        }

        val detectedSourceSpace = AndroidColorSpaceBridge.classify(boundsOptions.outColorSpace)
        val targetWorkingSpace = if (isRawDng) {
            WorkingColorSpace.DISPLAY_P3
        } else {
            ColorSpacePolicy.resolveWorkingColorSpace(detectedSourceSpace)
        }

        val orientation = readExifOrientation(uri)
        val sampleSize = computeInSampleSize(rawWidth, rawHeight, maxEdgePx)

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
            inPreferredColorSpace = AndroidColorSpaceBridge.toAndroidColorSpace(targetWorkingSpace)
        }

        val sampledBitmap = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: return ImageLoadResult.Failure(ImageProcessingError.DECODE_FAILED)

        val orientedBitmap = applyExifOrientation(sampledBitmap, orientation)
        if (orientedBitmap !== sampledBitmap) {
            sampledBitmap.recycle()
        }

        val (orientedSourceW, orientedSourceH) = if (isQuarterTurn(orientation)) {
            rawHeight to rawWidth
        } else {
            rawWidth to rawHeight
        }

        val targetSize = computeTargetSize(orientedBitmap.width, orientedBitmap.height, maxEdgePx)
        val finalBitmap = if (
            targetSize.first < orientedBitmap.width || targetSize.second < orientedBitmap.height
        ) {
            orientedBitmap.scale(targetSize.first, targetSize.second).also {
                orientedBitmap.recycle()
            }
        } else {
            orientedBitmap
        }

        val dynamicRange = if (isRawDng) {
            DynamicRangeType.SDR_8BIT
        } else {
            AndroidColorSpaceBridge.detectDynamicRange(
                bitmap = finalBitmap,
                colorSpace = boundsOptions.outColorSpace ?: finalBitmap.colorSpace,
                hasGainmapXmpHeader = hasGainmapXmpHeader(uri),
            )
        }
        val normalized = normalizeDecodedWorkingBitmap(finalBitmap, targetWorkingSpace)
        val actualWorkingSpace = AndroidColorSpaceBridge.toWorkingColorSpaceOrDefault(normalized.colorSpace)
        return ImageLoadResult.Success(
            WorkingImage(
                bitmap = normalized,
                sourceWidth = orientedSourceW,
                sourceHeight = orientedSourceH,
                sourceColorSpace = detectedSourceSpace,
                workingColorSpace = actualWorkingSpace,
                isRawDng = isRawDng,
                dynamicRange = dynamicRange,
                sourceGainmap = null,
            ),
        )
    }

    private fun normalizeDecodedWorkingBitmap(
        bitmap: Bitmap,
        targetWorkingSpace: WorkingColorSpace,
    ): Bitmap {
        if (bitmap.config == Bitmap.Config.ARGB_8888 && !bitmap.isMutable) {
            return bitmap
        }
        val converted = AndroidColorSpaceBridge.convertBitmapColorSpaceIfNeeded(
            source = bitmap,
            target = targetWorkingSpace,
        )
        if (converted !== bitmap) {
            bitmap.recycle()
        }
        return ensureSoftwareArgb8888(converted)
    }

    private fun extractGainmapSafely(bitmap: Bitmap): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return if (bitmap.hasGainmap()) bitmap.gainmap else null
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

    private fun hasGainmapXmpHeader(uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(64 * 1024)
                var totalRead = 0
                while (totalRead < buffer.size) {
                    val read = stream.read(buffer, totalRead, buffer.size - totalRead)
                    if (read <= 0) break
                    totalRead += read
                }
                MediaFormatDetector.containsGainmapXmpHeader(buffer, totalRead)
            } ?: false
        }.getOrDefault(false)
    }

    private fun ensureSoftwareArgb8888(bitmap: Bitmap): Bitmap {
        if (bitmap.config == Bitmap.Config.ARGB_8888 && !bitmap.isMutable) {
            return bitmap
        }
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false)
            ?: throw IOException("Unable to convert bitmap to ARGB_8888")
        if (copy !== bitmap) {
            bitmap.recycle()
        }
        return copy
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

    private fun computeTargetSize(width: Int, height: Int, maxEdgePx: Int): Pair<Int, Int> {
        val longest = max(width, height)
        if (longest <= maxEdgePx || longest <= 0) return width to height
        val scale = maxEdgePx.toFloat() / longest.toFloat()
        return (width * scale).roundToInt().coerceAtLeast(1) to
            (height * scale).roundToInt().coerceAtLeast(1)
    }

    private fun computeInSampleSize(width: Int, height: Int, maxEdgePx: Int): Int {
        var sampleSize = 1
        var longest = max(width, height)
        while (longest / 2 >= maxEdgePx) {
            sampleSize *= 2
            longest /= 2
        }
        return sampleSize
    }

    private fun decodeLinearDngFallback(uri: Uri, maxEdgePx: Int): ImageLoadResult? {
        val decoded = LinearDngWriter.decodeToArgb(
            openStream = { context.contentResolver.openInputStream(uri) },
            maxEdgePx = maxEdgePx,
        ) ?: return null

        val bmp = AndroidColorSpaceBridge.createTaggedBitmap(
            width = decoded.width,
            height = decoded.height,
            workingColorSpace = decoded.workingColorSpace,
        )
        AndroidColorSpaceBridge.writeNativeArgbPixels(bmp, decoded.argbPixels)
        return ImageLoadResult.Success(
            WorkingImage(
                bitmap = bmp,
                sourceWidth = decoded.sourceWidth,
                sourceHeight = decoded.sourceHeight,
                sourceColorSpace = when (decoded.workingColorSpace) {
                    WorkingColorSpace.DISPLAY_P3 -> SourceColorSpace.DISPLAY_P3
                    WorkingColorSpace.SRGB -> SourceColorSpace.SRGB
                },
                workingColorSpace = decoded.workingColorSpace,
                isRawDng = true,
                dynamicRange = DynamicRangeType.SDR_8BIT,
                sourceGainmap = null,
            ),
        )
    }

    companion object {
        const val DEFAULT_MAX_EDGE_PX = 2048
    }
}
