package com.craftexpress.app.data.model

import androidx.compose.runtime.Immutable
import com.craftexpress.app.editing.color.DynamicRangeType

@Immutable
data class LibraryPhoto(
    val id: String,
    val uri: String,
    val displayName: String,
    val mimeType: String?,
    val width: Int?,
    val height: Int?,
    val sizeBytes: Long?,
    val dateTakenEpochMs: Long?,
    val dateAddedEpochMs: Long,
    val isExportedCopy: Boolean = false,
    val sourcePhotoId: String? = null,
    val dateModifiedEpochMs: Long? = null,
    val bucketId: String? = null,
    val bucketDisplayName: String? = null,
    val relativePath: String? = null,
    val isRawDng: Boolean = false,
    val dynamicRange: DynamicRangeType = DynamicRangeType.SDR_8BIT,
)
