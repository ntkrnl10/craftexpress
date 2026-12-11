package com.craftexpress.app.data

import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.persistence.DraftRecipeHasher
import com.craftexpress.app.editing.persistence.LocalDraftThumbnailStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DraftsAndThumbnailsTest {

    private fun photo(id: String, dateTaken: Long): LibraryPhoto = LibraryPhoto(
        id = id,
        uri = "content://media/external/images/media/$id",
        displayName = "IMG_$id.jpg",
        mimeType = "image/jpeg",
        width = 1200,
        height = 900,
        sizeBytes = 100_000L,
        dateTakenEpochMs = dateTaken,
        dateAddedEpochMs = dateTaken,
    )

    @Test
    fun draftsFilterReturnsOnlyPhotosWithActiveDraftsAndSortsCleanly() {
        val photos = listOf(
            photo("p1", 100L),
            photo("p2", 300L),
            photo("p3", 200L),
        )
        val filtered = LibraryOrganizer.filterAndSort(
            photos = photos,
            filter = PhotoFilter.DRAFTS,
            sortOrder = PhotoSortOrder.DATE_TAKEN_DESC,
            favoriteIds = setOf("p1"),
            editedPhotoIds = setOf("p2", "p3"),
        )
        assertEquals(listOf("p2", "p3"), filtered.map { it.id })
    }

    @Test
    fun recipeHasherIsDeterministicAndChangesOnEdits() {
        val a = EditAdjustments.Default.copy(exposure = 0.4f)
        val b = EditAdjustments.Default.copy(exposure = 0.4f)
        val c = EditAdjustments.Default.copy(exposure = 0.8f)

        assertEquals(DraftRecipeHasher.computeHash(a), DraftRecipeHasher.computeHash(b))
        assertNotEquals(DraftRecipeHasher.computeHash(a), DraftRecipeHasher.computeHash(c))
    }

    @Test
    fun draftThumbnailStorePrunesOrphansAndDeletesDraftFiles() = runTest {
        val tempDir = Files.createTempDirectory("draft_thumbs_test").toFile()
        try {
            val encodeHex: (String) -> String = { raw ->
                raw.toByteArray(Charsets.UTF_8).joinToString("") { b ->
                    ((b.toInt() and 0xFF)).toString(16).padStart(2, '0')
                }
            }
            val keepFile = File(tempDir, "${encodeHex("photo-keep")}_11223344.jpg").apply { writeText("ok") }
            val orphanFile = File(tempDir, "${encodeHex("photo-orphan")}_aabbccdd.jpg").apply { writeText("old") }
            val tmpFile = File(tempDir, "stale.jpg.tmp").apply { writeText("tmp") }

            val store = LocalDraftThumbnailStore(tempDir)
            val before = store.getAllThumbnails()
            assertEquals(2, before.size)
            assertEquals("11223344", before["photo-keep"]?.recipeHash)

            store.pruneOrphans(activeDraftIds = setOf("photo-keep"))
            assertTrue(keepFile.exists())
            assertFalse(orphanFile.exists())
            assertFalse(tmpFile.exists())

            store.deleteThumbnail("photo-keep")
            assertFalse(keepFile.exists())
            assertTrue(store.getAllThumbnails().isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
