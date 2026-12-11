package com.craftexpress.app.data

import androidx.compose.runtime.Immutable
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.editing.export.ExportMediaStoreWriter

@Immutable
data class PhotoAlbum(
    val id: String,
    val name: String,
    val coverPhoto: LibraryPhoto,
    val photoCount: Int,
    val photos: List<LibraryPhoto>,
)

/**
 * Pure-Kotlin library filtering, sorting, exported discovery, and album grouping helpers.
 */
object LibraryOrganizer {

    private const val EXPORTED_BUCKET_ID = "craftexpress_exported"
    private const val DEFAULT_IMPORTED_BUCKET_ID = "imported_library"
    private const val DEFAULT_IMPORTED_ALBUM_NAME = "Imported"

    fun effectiveDateTaken(photo: LibraryPhoto): Long =
        photo.dateTakenEpochMs ?: photo.dateAddedEpochMs

    fun effectiveDateModified(photo: LibraryPhoto): Long =
        photo.dateModifiedEpochMs ?: photo.dateAddedEpochMs

    fun isExportedPhoto(photo: LibraryPhoto): Boolean =
        photo.isExportedCopy ||
            photo.relativePath?.contains(ExportMediaStoreWriter.ALBUM_DIR, ignoreCase = true) == true ||
            photo.bucketDisplayName.equals(ExportMediaStoreWriter.ALBUM_DIR, ignoreCase = true)

    fun sortPhotos(
        photos: List<LibraryPhoto>,
        sortOrder: PhotoSortOrder,
    ): List<LibraryPhoto> {
        if (photos.size <= 1) return photos
        val comparator = when (sortOrder) {
            PhotoSortOrder.DATE_TAKEN_DESC -> compareByDescending<LibraryPhoto> { effectiveDateTaken(it) }
                .thenByDescending { it.dateAddedEpochMs }
                .thenBy { it.id }
            PhotoSortOrder.DATE_TAKEN_ASC -> compareBy<LibraryPhoto> { effectiveDateTaken(it) }
                .thenBy { it.dateAddedEpochMs }
                .thenBy { it.id }
            PhotoSortOrder.DATE_MODIFIED_DESC -> compareByDescending<LibraryPhoto> { effectiveDateModified(it) }
                .thenByDescending { it.dateAddedEpochMs }
                .thenBy { it.id }
            PhotoSortOrder.SIZE_DESC -> compareByDescending<LibraryPhoto> { it.sizeBytes ?: 0L }
                .thenByDescending { effectiveDateTaken(it) }
                .thenBy { it.id }
            PhotoSortOrder.NAME_ASC -> compareBy<LibraryPhoto> { it.displayName.lowercase() }
                .thenByDescending { effectiveDateTaken(it) }
                .thenBy { it.id }
        }
        return photos.sortedWith(comparator)
    }

    fun filterAndSort(
        photos: List<LibraryPhoto>,
        filter: PhotoFilter,
        sortOrder: PhotoSortOrder,
        favoriteIds: Set<String>,
        editedPhotoIds: Set<String>,
        draftPhotoIds: Set<String> = editedPhotoIds,
    ): List<LibraryPhoto> {
        val filtered = when (filter) {
            PhotoFilter.ALL -> photos
            PhotoFilter.EDITED -> photos.filter { it.id in editedPhotoIds }
            PhotoFilter.FAVORITES -> photos.filter { it.id in favoriteIds }
            PhotoFilter.DRAFTS -> photos.filter { it.id in draftPhotoIds }
        }
        return sortPhotos(filtered, sortOrder)
    }

    fun filterExported(
        photos: List<LibraryPhoto>,
        sortOrder: PhotoSortOrder,
    ): List<LibraryPhoto> = sortPhotos(
        photos = photos.filter(::isExportedPhoto),
        sortOrder = sortOrder,
    )

    fun groupIntoAlbums(
        photos: List<LibraryPhoto>,
        sortOrder: PhotoSortOrder,
    ): List<PhotoAlbum> {
        if (photos.isEmpty()) return emptyList()

        val grouped = linkedMapOf<String, MutableList<LibraryPhoto>>()
        val names = hashMapOf<String, String>()

        for (photo in photos) {
            val (bucketKey, bucketName) = resolveBucket(photo)
            grouped.getOrPut(bucketKey) { mutableListOf() }.add(photo)
            names.putIfAbsent(bucketKey, bucketName)
        }

        return grouped.entries.map { (bucketId, items) ->
            val sorted = sortPhotos(items, sortOrder)
            PhotoAlbum(
                id = bucketId,
                name = names[bucketId] ?: DEFAULT_IMPORTED_ALBUM_NAME,
                coverPhoto = sorted.first(),
                photoCount = sorted.size,
                photos = sorted,
            )
        }.sortedWith(
            compareByDescending<PhotoAlbum> { it.photoCount }
                .thenBy { it.name.lowercase() },
        )
    }

    private fun resolveBucket(photo: LibraryPhoto): Pair<String, String> {
        val displayName = photo.bucketDisplayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: folderNameFromRelativePath(photo.relativePath)
        val bucketId = photo.bucketId?.trim()?.takeIf { it.isNotEmpty() }

        return when {
            bucketId != null && displayName != null -> bucketId to displayName
            bucketId != null -> bucketId to bucketId
            displayName != null -> "name:${displayName.lowercase()}" to displayName
            isExportedPhoto(photo) -> EXPORTED_BUCKET_ID to ExportMediaStoreWriter.ALBUM_DIR
            else -> DEFAULT_IMPORTED_BUCKET_ID to DEFAULT_IMPORTED_ALBUM_NAME
        }
    }

    private fun folderNameFromRelativePath(relativePath: String?): String? {
        val clean = relativePath?.trim()?.trimEnd('/') ?: return null
        if (clean.isEmpty()) return null
        return clean.substringAfterLast('/').takeIf { it.isNotBlank() }
    }
}
