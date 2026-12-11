package com.craftexpress.app.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.data.model.PhotoExifDetails
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.DynamicRangeType
import com.craftexpress.app.editing.color.MediaFormatDetector
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.export.LinearDngWriter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale

class AndroidPhotoMetadataReader(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : PhotoMetadataReader {

    override suspend fun readBasicMetadata(uriString: String): BasicPhotoMetadata? =
        withContext(ioDispatcher) {
            val uri = parseUri(uriString) ?: return@withContext null
            val resolver = context.contentResolver

            val openable = queryOpenableColumns(uri)
            val bucketMeta = queryMediaStoreBucketMetadata(uri)
            val rawMimeType = runCatching { resolver.getType(uri) }.getOrNull()

            val exifSummary = readExifSummary(uri)
            val headerInfo = readImageHeader(uri)

            // If we cannot open the stream for either bounds or EXIF and have no size, treat as unreadable.
            if (headerInfo == null && exifSummary == null && openable.sizeBytes == null) {
                return@withContext null
            }

            val rawWidth = headerInfo?.width ?: exifSummary?.pixelWidth
            val rawHeight = headerInfo?.height ?: exifSummary?.pixelHeight
            val (width, height) = applyOrientationToDimensions(
                width = rawWidth,
                height = rawHeight,
                orientation = exifSummary?.orientation ?: ExifInterface.ORIENTATION_NORMAL,
            )

            val displayName = openable.displayName
                ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "Untitled"
            val normalizedMime = MediaFormatDetector.normalizeMimeType(
                mimeType = rawMimeType,
                displayName = displayName,
                uriString = uriString,
            )
            val isRawDng = MediaFormatDetector.isDngSource(
                mimeType = normalizedMime,
                displayName = displayName,
                uriString = uriString,
            )
            val dynamicRange = when {
                isRawDng -> DynamicRangeType.SDR_8BIT
                hasGainmapXmpHeader(uri) -> DynamicRangeType.ULTRA_HDR_GAINMAP
                headerInfo?.isHdrColorSpace == true -> DynamicRangeType.HDR_10BIT
                else -> DynamicRangeType.SDR_8BIT
            }

            BasicPhotoMetadata(
                displayName = displayName,
                mimeType = normalizedMime,
                width = width,
                height = height,
                sizeBytes = openable.sizeBytes,
                dateTakenEpochMs = exifSummary?.dateTakenEpochMs,
                dateModifiedEpochMs = bucketMeta.dateModifiedEpochMs,
                bucketId = bucketMeta.bucketId,
                bucketDisplayName = bucketMeta.bucketDisplayName,
                relativePath = bucketMeta.relativePath,
                isRawDng = isRawDng,
                dynamicRange = dynamicRange,
            )
        }

    override suspend fun readExifDetails(photo: LibraryPhoto): PhotoExifDetails =
        withContext(ioDispatcher) {
            val uri = parseUri(photo.uri)
            val exifSummary = if (uri != null) readExifSummary(uri) else null
            val detectedColorSpace = if (uri != null) readSourceColorSpace(uri) else null
            val isRawDng = photo.isRawDng || MediaFormatDetector.isDngSource(
                mimeType = photo.mimeType,
                displayName = photo.displayName,
                uriString = photo.uri,
            )
            val detectedDynamicRange = if (isRawDng) {
                DynamicRangeType.SDR_8BIT
            } else if (photo.dynamicRange.isHdr) {
                photo.dynamicRange
            } else if (uri != null) {
                detectDynamicRange(uri)
            } else {
                DynamicRangeType.SDR_8BIT
            }

            val effectiveWidth = photo.width ?: exifSummary?.pixelWidth
            val effectiveHeight = photo.height ?: exifSummary?.pixelHeight
            val (orientedWidth, orientedHeight) = applyOrientationToDimensions(
                width = effectiveWidth,
                height = effectiveHeight,
                orientation = exifSummary?.orientation ?: ExifInterface.ORIENTATION_NORMAL,
            )

            val timestamp = photo.dateTakenEpochMs ?: exifSummary?.dateTakenEpochMs

            PhotoExifDetails(
                displayName = photo.displayName,
                dimensions = PhotoMetadataFormatter.formatDimensions(orientedWidth, orientedHeight),
                fileSize = PhotoMetadataFormatter.formatFileSize(photo.sizeBytes),
                mimeType = MediaFormatDetector.normalizeMimeType(photo.mimeType, photo.displayName, photo.uri),
                dateTaken = PhotoMetadataFormatter.formatTimestamp(timestamp),
                camera = PhotoMetadataFormatter.formatCameraName(
                    make = exifSummary?.make,
                    model = exifSummary?.model,
                ),
                focalLength = PhotoMetadataFormatter.formatFocalLength(exifSummary?.focalLengthMm),
                aperture = PhotoMetadataFormatter.formatAperture(exifSummary?.aperture),
                exposureTime = PhotoMetadataFormatter.formatExposureTime(exifSummary?.exposureSeconds),
                iso = PhotoMetadataFormatter.formatIso(exifSummary?.iso),
                colorSpace = detectedColorSpace?.displayLabel,
                sourceColorSpace = detectedColorSpace ?: SourceColorSpace.UNKNOWN,
                focalLengthMm = exifSummary?.focalLengthMm,
                focalLength35mm = exifSummary?.focalLength35mm,
                lensModel = exifSummary?.lensModel,
                dynamicRange = detectedDynamicRange,
                isRawDng = isRawDng,
            )
        }

    override suspend fun isReadable(uriString: String): Boolean = withContext(ioDispatcher) {
        val uri = parseUri(uriString) ?: return@withContext false
        try {
            context.contentResolver.openInputStream(uri)?.use { true } ?: false
        } catch (_: SecurityException) {
            false
        } catch (_: IOException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun parseUri(uriString: String): Uri? =
        runCatching { uriString.toUri() }.getOrNull()

    private fun queryOpenableColumns(uri: Uri): OpenableInfo {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use OpenableInfo(null, null)
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    cursor.getString(nameIndex)
                } else {
                    null
                }
                val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    cursor.getLong(sizeIndex)
                } else {
                    null
                }
                OpenableInfo(displayName = name, sizeBytes = size)
            } ?: OpenableInfo(null, null)
        } catch (_: SecurityException) {
            OpenableInfo(null, null)
        } catch (_: IllegalArgumentException) {
            OpenableInfo(null, null)
        }
    }

    private fun queryMediaStoreBucketMetadata(uri: Uri): MediaStoreBucketMetadata {
        val projection = buildList {
            add(MediaStore.Images.Media.BUCKET_ID)
            add(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            add(MediaStore.Images.Media.DATE_MODIFIED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
            }
        }.toTypedArray()

        return try {
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use MediaStoreBucketMetadata()
                val bucketIdIdx = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)
                val bucketNameIdx = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val dateModIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                val relPathIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else {
                    -1
                }

                val bucketId = if (bucketIdIdx >= 0 && !cursor.isNull(bucketIdIdx)) {
                    cursor.getString(bucketIdIdx)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
                val bucketName = if (bucketNameIdx >= 0 && !cursor.isNull(bucketNameIdx)) {
                    cursor.getString(bucketNameIdx)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
                val rawMod = if (dateModIdx >= 0 && !cursor.isNull(dateModIdx)) {
                    cursor.getLong(dateModIdx).takeIf { it > 0L }
                } else {
                    null
                }
                val dateModifiedMs = rawMod?.let { value ->
                    if (value < 10_000_000_000L) value * 1000L else value
                }
                val relativePath = if (relPathIdx >= 0 && !cursor.isNull(relPathIdx)) {
                    cursor.getString(relPathIdx)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
                MediaStoreBucketMetadata(
                    dateModifiedEpochMs = dateModifiedMs,
                    bucketId = bucketId,
                    bucketDisplayName = bucketName,
                    relativePath = relativePath,
                )
            } ?: MediaStoreBucketMetadata()
        } catch (_: SecurityException) {
            MediaStoreBucketMetadata()
        } catch (_: IllegalArgumentException) {
            MediaStoreBucketMetadata()
        } catch (_: UnsupportedOperationException) {
            MediaStoreBucketMetadata()
        }
    }

    private fun readSourceColorSpace(uri: Uri): SourceColorSpace? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val options = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeStream(stream, null, options)
                if (options.outWidth > 0 && options.outHeight > 0) {
                    AndroidColorSpaceBridge.classify(options.outColorSpace)
                } else {
                    null
                }
            }
        } catch (_: SecurityException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun detectDynamicRange(uri: Uri): DynamicRangeType {
        if (hasGainmapXmpHeader(uri)) {
            return DynamicRangeType.ULTRA_HDR_GAINMAP
        }
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val options = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeStream(stream, null, options)
                if (AndroidColorSpaceBridge.isHdrColorSpace(options.outColorSpace)) {
                    DynamicRangeType.HDR_10BIT
                } else {
                    DynamicRangeType.SDR_8BIT
                }
            } ?: DynamicRangeType.SDR_8BIT
        } catch (_: SecurityException) {
            DynamicRangeType.SDR_8BIT
        } catch (_: IOException) {
            DynamicRangeType.SDR_8BIT
        } catch (_: IllegalArgumentException) {
            DynamicRangeType.SDR_8BIT
        }
    }

    private fun hasGainmapXmpHeader(uri: Uri): Boolean {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(HEADER_SCAN_BYTES)
                var totalRead = 0
                while (totalRead < buffer.size) {
                    val read = stream.read(buffer, totalRead, buffer.size - totalRead)
                    if (read <= 0) break
                    totalRead += read
                }
                MediaFormatDetector.containsGainmapXmpHeader(buffer, totalRead)
            } ?: false
        } catch (_: SecurityException) {
            false
        } catch (_: IOException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun readImageHeader(uri: Uri): ImageHeaderInfo? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val options = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeStream(stream, null, options)
                if (options.outWidth > 0 && options.outHeight > 0) {
                    ImageHeaderInfo(
                        width = options.outWidth,
                        height = options.outHeight,
                        isHdrColorSpace = AndroidColorSpaceBridge.isHdrColorSpace(options.outColorSpace),
                    )
                } else {
                    context.contentResolver.openInputStream(uri)?.use { dngStream ->
                        LinearDngWriter.readHeader(dngStream)?.let {
                            ImageHeaderInfo(
                                width = it.width,
                                height = it.height,
                                isHdrColorSpace = false,
                            )
                        }
                    }
                }
            }
        } catch (_: SecurityException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun readExifSummary(uri: Uri): ExifSummary? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
                val width = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0).takeIf { it > 0 }
                    ?: exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0).takeIf { it > 0 }
                val height = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0).takeIf { it > 0 }
                    ?: exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0).takeIf { it > 0 }

                val aperture = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, -1.0)
                    .takeIf { it > 0.0 }
                val exposure = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, -1.0)
                    .takeIf { it > 0.0 }
                val focalLength = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)
                    .takeIf { it > 0.0 }
                val focalLength35mm = exif.getAttributeInt(
                    ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
                    -1,
                ).takeIf { it > 0 }
                val lensModel = exif.getAttribute(ExifInterface.TAG_LENS_MODEL)
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                val iso = exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, -1)
                    .takeIf { it > 0 }
                val dateTaken = parseExifDateTime(
                    exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                        ?: exif.getAttribute(ExifInterface.TAG_DATETIME),
                )

                ExifSummary(
                    orientation = orientation,
                    pixelWidth = width,
                    pixelHeight = height,
                    make = exif.getAttribute(ExifInterface.TAG_MAKE),
                    model = exif.getAttribute(ExifInterface.TAG_MODEL),
                    focalLengthMm = focalLength,
                    focalLength35mm = focalLength35mm,
                    lensModel = lensModel,
                    aperture = aperture,
                    exposureSeconds = exposure,
                    iso = iso,
                    dateTakenEpochMs = dateTaken,
                )
            }
        } catch (_: SecurityException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun applyOrientationToDimensions(
        width: Int?,
        height: Int?,
        orientation: Int,
    ): Pair<Int?, Int?> {
        if (width == null || height == null) return width to height
        return when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_TRANSVERSE,
            -> height to width
            else -> width to height
        }
    }

    private fun parseExifDateTime(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(raw.trim())?.time
        }.getOrNull()
    }

    private data class ImageHeaderInfo(
        val width: Int,
        val height: Int,
        val isHdrColorSpace: Boolean,
    )

    private data class OpenableInfo(
        val displayName: String?,
        val sizeBytes: Long?,
    )

    private data class MediaStoreBucketMetadata(
        val dateModifiedEpochMs: Long? = null,
        val bucketId: String? = null,
        val bucketDisplayName: String? = null,
        val relativePath: String? = null,
    )

    private data class ExifSummary(
        val orientation: Int,
        val pixelWidth: Int?,
        val pixelHeight: Int?,
        val make: String?,
        val model: String?,
        val focalLengthMm: Double?,
        val focalLength35mm: Int?,
        val lensModel: String?,
        val aperture: Double?,
        val exposureSeconds: Double?,
        val iso: Int?,
        val dateTakenEpochMs: Long?,
    )

    private companion object {
        const val HEADER_SCAN_BYTES = 64 * 1024
    }
}
