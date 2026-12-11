package com.craftexpress.app.data

import com.craftexpress.app.data.model.ImportResult
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.data.model.PhotoExifDetails
import com.craftexpress.app.editing.color.DynamicRangeType
import kotlinx.coroutines.flow.StateFlow

interface PhotoLibraryRepository {
    val photos: StateFlow<List<LibraryPhoto>>
    suspend fun loadLibrary()
    suspend fun importPhotos(uriStrings: List<String>): ImportResult
    suspend fun importExternalPhoto(uriString: String): LibraryPhoto? = null
    suspend fun registerExportedPhoto(
        uriString: String,
        displayName: String,
        mimeType: String,
        width: Int,
        height: Int,
        sizeBytes: Long?,
        dateTakenEpochMs: Long?,
        sourcePhotoId: String,
    ): LibraryPhoto

    suspend fun registerExportedPhoto(
        uriString: String,
        displayName: String,
        mimeType: String,
        width: Int,
        height: Int,
        sizeBytes: Long?,
        dateTakenEpochMs: Long?,
        sourcePhotoId: String,
        dynamicRange: DynamicRangeType,
    ): LibraryPhoto = registerExportedPhoto(
        uriString = uriString,
        displayName = displayName,
        mimeType = mimeType,
        width = width,
        height = height,
        sizeBytes = sizeBytes,
        dateTakenEpochMs = dateTakenEpochMs,
        sourcePhotoId = sourcePhotoId,
    )

    suspend fun removePhoto(photoId: String): LibraryPhoto?
    suspend fun restorePhoto(photo: LibraryPhoto)
    suspend fun readPhotoDetails(photo: LibraryPhoto): PhotoExifDetails
    suspend fun isPhotoReadable(uriString: String): Boolean
}
