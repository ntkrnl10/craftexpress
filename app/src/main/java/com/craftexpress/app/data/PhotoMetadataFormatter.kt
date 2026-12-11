package com.craftexpress.app.data

import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

object PhotoMetadataFormatter {

    fun formatDimensions(width: Int?, height: Int?): String? {
        if (width == null || height == null || width <= 0 || height <= 0) return null
        return "$width × $height"
    }

    fun formatFileSize(sizeBytes: Long?): String? {
        if (sizeBytes == null || sizeBytes <= 0L) return null
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            sizeBytes < kb -> "$sizeBytes B"
            sizeBytes < mb -> String.format(Locale.US, "%.0f KB", sizeBytes / kb)
            sizeBytes < gb -> String.format(Locale.US, "%.1f MB", sizeBytes / mb)
            else -> String.format(Locale.US, "%.2f GB", sizeBytes / gb)
        }
    }

    fun formatAperture(fNumber: Double?): String? {
        if (fNumber == null || !fNumber.isFinite() || fNumber <= 0.0) return null
        val rounded = (fNumber * 10.0).roundToInt() / 10.0
        return if (abs(rounded - rounded.roundToInt()) < 0.05) {
            "f/${rounded.roundToInt()}"
        } else {
            String.format(Locale.US, "f/%.1f", rounded)
        }
    }

    fun formatExposureTime(seconds: Double?): String? {
        if (seconds == null || !seconds.isFinite() || seconds <= 0.0) return null
        return if (seconds < 0.5) {
            val denominator = (1.0 / seconds).roundToLong().coerceAtLeast(1L)
            "1/$denominator s"
        } else {
            val rounded = (seconds * 10.0).roundToInt() / 10.0
            if (abs(rounded - rounded.roundToInt()) < 0.05) {
                "${rounded.roundToInt()} s"
            } else {
                String.format(Locale.US, "%.1f s", rounded)
            }
        }
    }

    fun formatFocalLength(focalLengthMm: Double?): String? {
        if (focalLengthMm == null || !focalLengthMm.isFinite() || focalLengthMm <= 0.0) return null
        val rounded = (focalLengthMm * 10.0).roundToInt() / 10.0
        return if (abs(rounded - rounded.roundToInt()) < 0.05) {
            "${rounded.roundToInt()} mm"
        } else {
            String.format(Locale.US, "%.1f mm", rounded)
        }
    }

    fun formatIso(iso: Int?): String? {
        if (iso == null || iso <= 0) return null
        return "ISO $iso"
    }

    fun formatCameraName(make: String?, model: String?): String? {
        val cleanMake = make?.trim()?.takeIf { it.isNotEmpty() }
        val cleanModel = model?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            cleanMake != null && cleanModel != null -> {
                if (cleanModel.startsWith(cleanMake, ignoreCase = true)) {
                    cleanModel
                } else {
                    "$cleanMake $cleanModel"
                }
            }
            cleanModel != null -> cleanModel
            cleanMake != null -> cleanMake
            else -> null
        }
    }

    fun formatTimestamp(epochMs: Long?): String? {
        if (epochMs == null || epochMs <= 0L) return null
        val formatter = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        return formatter.format(Date(epochMs))
    }
}
