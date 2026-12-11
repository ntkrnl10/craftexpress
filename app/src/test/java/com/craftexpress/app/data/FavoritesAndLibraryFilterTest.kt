package com.craftexpress.app.data

import com.craftexpress.app.data.model.LibraryPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FavoritesAndLibraryFilterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun favoritesRepositoryPersistsTogglesAndReloadsLocally() = runTest {
        val file = File(tempFolder.root, "favorites.json")
        val repo = LocalFavoritesRepository(file, Dispatchers.Unconfined)

        assertTrue(repo.toggleFavorite("p-1"))
        assertTrue(repo.toggleFavorite("p-2"))
        assertFalse(repo.toggleFavorite("p-1"))
        assertEquals(setOf("p-2"), repo.favoriteIds.value)
        assertFalse(repo.isFavorite("p-1"))
        assertTrue(repo.isFavorite("p-2"))

        // Reload in a fresh instance from disk
        val reloaded = LocalFavoritesRepository(file, Dispatchers.Unconfined)
        reloaded.loadFavorites()
        assertEquals(setOf("p-2"), reloaded.favoriteIds.value)

        // Tolerates corrupt JSON gracefully
        file.writeText("{not-valid-json")
        val recovered = LocalFavoritesRepository(file, Dispatchers.Unconfined)
        recovered.loadFavorites()
        assertTrue(recovered.favoriteIds.value.isEmpty())
    }

    @Test
    fun libraryPreferencesRepositoryPersistsSortOrder() = runTest {
        val file = File(tempFolder.root, "prefs.json")
        val repo = LocalLibraryPreferencesRepository(file, Dispatchers.Unconfined)
        assertEquals(PhotoSortOrder.DATE_TAKEN_DESC, repo.sortOrder.value)

        repo.setSortOrder(PhotoSortOrder.SIZE_DESC)
        val reloaded = LocalLibraryPreferencesRepository(file, Dispatchers.Unconfined)
        assertEquals(PhotoSortOrder.SIZE_DESC, reloaded.sortOrder.value)
    }

    @Test
    fun filterAndSortCoversAllFiltersAndAllSortOrders() {
        val p1 = samplePhoto(
            id = "p-1",
            name = "Zebra.jpg",
            dateTaken = 1_000L,
            dateModified = 5_000L,
            sizeBytes = 500L,
        )
        val p2 = samplePhoto(
            id = "p-2",
            name = "Alpha.jpg",
            dateTaken = 3_000L,
            dateModified = 2_000L,
            sizeBytes = 3_000L,
        )
        val p3 = samplePhoto(
            id = "p-3",
            name = "Middle.jpg",
            dateTaken = 2_000L,
            dateModified = 9_000L,
            sizeBytes = 1_200L,
            isExported = true,
        )
        val all = listOf(p1, p2, p3)
        val favorites = setOf("p-1", "p-3")
        val edited = setOf("p-2", "p-3")

        // Filters
        assertEquals(
            listOf(p2, p3, p1),
            LibraryOrganizer.filterAndSort(all, PhotoFilter.ALL, PhotoSortOrder.DATE_TAKEN_DESC, favorites, edited),
        )
        assertEquals(
            listOf(p2, p3),
            LibraryOrganizer.filterAndSort(all, PhotoFilter.EDITED, PhotoSortOrder.DATE_TAKEN_DESC, favorites, edited),
        )
        assertEquals(
            listOf(p3, p1),
            LibraryOrganizer.filterAndSort(all, PhotoFilter.FAVORITES, PhotoSortOrder.DATE_TAKEN_DESC, favorites, edited),
        )

        // Sort orders
        assertEquals(
            listOf(p1, p3, p2),
            LibraryOrganizer.sortPhotos(all, PhotoSortOrder.DATE_TAKEN_ASC),
        )
        assertEquals(
            listOf(p3, p1, p2),
            LibraryOrganizer.sortPhotos(all, PhotoSortOrder.DATE_MODIFIED_DESC),
        )
        assertEquals(
            listOf(p2, p3, p1),
            LibraryOrganizer.sortPhotos(all, PhotoSortOrder.SIZE_DESC),
        )
        assertEquals(
            listOf(p2, p3, p1),
            LibraryOrganizer.sortPhotos(all, PhotoSortOrder.NAME_ASC),
        )
    }

    @Test
    fun groupIntoAlbumsAndFilterExportedMatchCountsCoverAndFolder() {
        val cam1 = samplePhoto(
            id = "cam-1",
            name = "IMG_001.jpg",
            dateTaken = 1_000L,
            bucketId = "b-cam",
            bucketName = "Camera",
            relativePath = "DCIM/Camera/",
        )
        val cam2 = samplePhoto(
            id = "cam-2",
            name = "IMG_002.jpg",
            dateTaken = 4_000L,
            bucketId = "b-cam",
            bucketName = "Camera",
            relativePath = "DCIM/Camera/",
        )
        val shot1 = samplePhoto(
            id = "shot-1",
            name = "Screenshot_1.png",
            dateTaken = 2_000L,
            bucketId = "b-shot",
            bucketName = "Screenshots",
            relativePath = "Pictures/Screenshots/",
        )
        val exp1 = samplePhoto(
            id = "exp-1",
            name = "IMG_001_CraftExpress.jpg",
            dateTaken = 5_000L,
            bucketId = "b-exp",
            bucketName = "CraftExpress",
            relativePath = "Pictures/CraftExpress/",
            isExported = true,
        )

        val all = listOf(cam1, shot1, cam2, exp1)
        val albums = LibraryOrganizer.groupIntoAlbums(all, PhotoSortOrder.DATE_TAKEN_DESC)
        assertEquals(3, albums.size)

        val cameraAlbum = albums.first()
        assertEquals("Camera", cameraAlbum.name)
        assertEquals(2, cameraAlbum.photoCount)
        assertEquals(cam2, cameraAlbum.coverPhoto)

        val exported = LibraryOrganizer.filterExported(all, PhotoSortOrder.DATE_TAKEN_DESC)
        assertEquals(listOf(exp1), exported)
    }

    private fun samplePhoto(
        id: String,
        name: String,
        dateTaken: Long,
        dateModified: Long? = null,
        sizeBytes: Long? = 1_000L,
        bucketId: String? = null,
        bucketName: String? = null,
        relativePath: String? = null,
        isExported: Boolean = false,
    ) = LibraryPhoto(
        id = id,
        uri = "content://media/$id",
        displayName = name,
        mimeType = "image/jpeg",
        width = 4000,
        height = 3000,
        sizeBytes = sizeBytes,
        dateTakenEpochMs = dateTaken,
        dateAddedEpochMs = dateTaken,
        isExportedCopy = isExported,
        dateModifiedEpochMs = dateModified,
        bucketId = bucketId,
        bucketDisplayName = bucketName,
        relativePath = relativePath,
    )
}
