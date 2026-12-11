package com.craftexpress.app.editing.export

import com.craftexpress.app.editing.color.SourceColorSpace

enum class ExportStage {
    DECODING,
    PROCESSING,
    ENCODING,
    WRITING_METADATA,
    SAVING,
}

data class ExportProgress(
    val stage: ExportStage,
    val fraction: Float,
)

enum class ExportError {
    SOURCE_UNREADABLE,
    UNSUPPORTED_FORMAT,
    DECODE_FAILED,
    OUT_OF_MEMORY,
    ENCODE_FAILED,
    STORAGE_FAILED,
}

data class ExportResult(
    val exportedUri: String,
    val displayName: String,
    val format: ExportFormat,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val outputColorSpace: ExportColorSpace,
    val metadataPreserved: Boolean,
    val locationIncluded: Boolean,
    val dateTakenEpochMs: Long? = null,
    val sourceColorSpace: SourceColorSpace = SourceColorSpace.UNKNOWN,
    val wasColorConverted: Boolean = false,
    val hasIccEmbeddingCaveat: Boolean = false,
    val dynamicRange: ExportDynamicRange = ExportDynamicRange.SDR_8BIT,
    val externalResultUri: String? = null,
)

sealed interface ExportOutcome {
    data class Success(val result: ExportResult) : ExportOutcome
    data class Failure(
        val error: ExportError,
        val message: String? = null,
    ) : ExportOutcome

    data object Cancelled : ExportOutcome
}
