package com.craftexpress.app.editing.export

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ExportFileNameGenerator {

    private val UNSAFE_CHARS_REGEX = Regex("[^A-Za-z0-9._-]")
    private val PREVIOUS_EXPORT_SUFFIX_REGEX = Regex("_CraftExpress_\\d{8}_\\d{6}(?:_\\d+)?$")

    fun generate(
        sourceDisplayName: String,
        format: ExportFormat,
        timestampEpochMs: Long = System.currentTimeMillis(),
        overrideExtension: String? = null,
    ): String {
        val withoutExtension = sourceDisplayName
            .substringBeforeLast('.')
            .trim()
            .replace(PREVIOUS_EXPORT_SUFFIX_REGEX, "")
            .replace(UNSAFE_CHARS_REGEX, "_")
            .trim('_')
            .takeIf { it.isNotEmpty() }
            ?: "Photo"

        val boundedBase = withoutExtension.take(64)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestampEpochMs))
        val ext = overrideExtension?.takeIf { it.isNotBlank() } ?: format.extension
        return "${boundedBase}_CraftExpress_${stamp}.$ext"
    }
}
