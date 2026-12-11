package com.craftexpress.app.data

import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.data.model.PhotoExifDetails
import com.craftexpress.app.editing.color.DynamicRangeType

data class BasicPhotoMetadata(
    val displayName: String,
    val mimeType: String?,
    val width: Int?,
    val height: Int?,
    val sizeBytes: Long?,
    val dateTakenEpochMs: Long?,
    val dateModifiedEpochMs: Long? = null,
    val bucketId: String? = null,
    val bucketDisplayName: String? = null,
    val relativePath: String? = null,
    val isRawDng: Boolean = false,
    val dynamicRange: DynamicRangeType = DynamicRangeType.SDR_8BIT,
)

interface PhotoMetadataReader {
    suspend fun readBasicMetadata(uriString: String): BasicPhotoMetadata?
    suspend fun readExifDetails(photo: LibraryPhoto): PhotoExifDetails
    suspend fun isReadable(uriString: String): Boolean
}
