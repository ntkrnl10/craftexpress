package com.craftexpress.app.editing.export

import android.content.Context
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.craftexpress.app.editing.color.ColorSpacePolicy
import com.craftexpress.app.editing.color.WorkingColorSpace
import java.io.File

internal object ExportExifMetadataWriter {

    /**
     * Copies allowed EXIF tags from [sourceUri] to [targetFile], normalizing
     * orientation to [ExifInterface.ORIENTATION_NORMAL] because exported pixels
     * are already upright, setting [ExifInterface.TAG_COLOR_SPACE] to match
     * [outputWorkingColorSpace], and omitting GPS tags unless opted in.
     *
     * Returns true if EXIF attributes were successfully written.
     */
    fun writeMetadata(
        context: Context,
        sourceUri: Uri,
        targetFile: File,
        width: Int,
        height: Int,
        settings: ExportSettings,
        outputWorkingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
    ): Boolean {
        if (settings.format == ExportFormat.DNG ||
            targetFile.extension.equals("dng", ignoreCase = true)
        ) {
            // Never mutate DNG IFD0 tags with ExifInterface.saveAttributes(), which can corrupt DNGVersion/StripOffsets.
            return false
        }
        return runCatching {
            val targetExif = ExifInterface(targetFile)

            if (settings.includeMetadata) {
                context.contentResolver.openInputStream(sourceUri)?.use { stream ->
                    val sourceExif = ExifInterface(stream)
                    val tags = ExifTagPolicy.tagsToCopy(
                        includeMetadata = true,
                        includeLocationMetadata = settings.includeLocationMetadata,
                    )
                    for (tag in tags) {
                        val value = sourceExif.getAttribute(tag)
                        if (value != null) {
                            targetExif.setAttribute(tag, value)
                        }
                    }
                }
            }

            if (!settings.includeLocationMetadata) {
                for (gpsTag in ExifTagPolicy.GPS_TAGS) {
                    targetExif.setAttribute(gpsTag, null)
                }
            }

            targetExif.setAttribute(
                ExifInterface.TAG_COLOR_SPACE,
                ColorSpacePolicy.exifColorSpaceTagValue(outputWorkingColorSpace),
            )
            targetExif.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString(),
            )
            targetExif.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, width.toString())
            targetExif.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, height.toString())
            targetExif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, width.toString())
            targetExif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, height.toString())
            targetExif.setAttribute(ExifInterface.TAG_SOFTWARE, "CraftExpress")
            targetExif.saveAttributes()
            true
        }.getOrDefault(false)
    }

    /**
     * Reads safe non-destructive camera & timestamp tags from [sourceUri] for embedding
     * directly inside Linear DNG IFD0 without calling [ExifInterface.saveAttributes].
     */
    fun readBasicDngCameraMetadata(
        context: Context,
        sourceUri: Uri,
        settings: ExportSettings,
    ): LinearDngMetadata {
        if (!settings.includeMetadata) {
            return LinearDngMetadata()
        }
        return runCatching {
            context.contentResolver.openInputStream(sourceUri)?.use { stream ->
                val exif = ExifInterface(stream)
                LinearDngMetadata(
                    make = exif.getAttribute(ExifInterface.TAG_MAKE),
                    model = exif.getAttribute(ExifInterface.TAG_MODEL),
                    dateTime = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                        ?: exif.getAttribute(ExifInterface.TAG_DATETIME),
                )
            } ?: LinearDngMetadata()
        }.getOrDefault(LinearDngMetadata())
    }
}
