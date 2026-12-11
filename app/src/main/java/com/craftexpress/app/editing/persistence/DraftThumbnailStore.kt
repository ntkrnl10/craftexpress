package com.craftexpress.app.editing.persistence

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import com.craftexpress.app.editing.model.EditAdjustments
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

@Immutable
data class DraftThumbnailInfo(
    val filePath: String,
    val recipeHash: String,
)

/**
 * Computes a deterministic hash for [EditAdjustments] so Coil & disk draft thumbnail caches
 * immediately reflect edits while avoiding stale frames.
 */
object DraftRecipeHasher {
    fun computeHash(adjustments: EditAdjustments): String {
        val sb = StringBuilder(256)
        EditSessionSerializer.appendAdjustmentsFields(
            sb = sb,
            validated = adjustments.validated(),
            includeGeometry = true,
        )
        var hash = 0x811c9dc5.toInt()
        for (i in 0 until sb.length) {
            hash = hash xor sb[i].code
            hash *= 0x01000193
        }
        return Integer.toHexString(hash).padStart(8, '0')
    }
}

interface DraftThumbnailStore {
    suspend fun getAllThumbnails(): Map<String, DraftThumbnailInfo>
    suspend fun saveThumbnail(
        photoId: String,
        recipeHash: String,
        bitmap: Bitmap,
    ): DraftThumbnailInfo?

    suspend fun deleteThumbnail(photoId: String)
    suspend fun pruneOrphans(activeDraftIds: Set<String>)
}

class NoOpDraftThumbnailStore : DraftThumbnailStore {
    override suspend fun getAllThumbnails(): Map<String, DraftThumbnailInfo> = emptyMap()

    override suspend fun saveThumbnail(
        photoId: String,
        recipeHash: String,
        bitmap: Bitmap,
    ): DraftThumbnailInfo? = null

    override suspend fun deleteThumbnail(photoId: String) = Unit

    override suspend fun pruneOrphans(activeDraftIds: Set<String>) = Unit
}

/**
 * Local disk cache for lightweight 320px JPEG edited draft thumbnails keyed by `photoId` + `recipeHash`.
 */
class LocalDraftThumbnailStore(
    private val storageDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : DraftThumbnailStore {

    private val mutex = Mutex()

    override suspend fun getAllThumbnails(): Map<String, DraftThumbnailInfo> = withContext(ioDispatcher) {
        mutex.withLock {
            if (!storageDir.exists()) return@withLock emptyMap()
            val files = storageDir.listFiles { entry ->
                entry.isFile && entry.name.endsWith(FILE_EXTENSION)
            } ?: return@withLock emptyMap()

            val result = HashMap<String, DraftThumbnailInfo>(files.size)
            for (file in files) {
                val (photoId, recipeHash) = parseFilename(file.name) ?: continue
                result[photoId] = DraftThumbnailInfo(
                    filePath = file.absolutePath,
                    recipeHash = recipeHash,
                )
            }
            result
        }
    }

    override suspend fun saveThumbnail(
        photoId: String,
        recipeHash: String,
        bitmap: Bitmap,
    ): DraftThumbnailInfo? = withContext(ioDispatcher) {
        if (photoId.isBlank() || bitmap.isRecycled) return@withContext null
        val cleanHash = recipeHash.filter { it.isLetterOrDigit() }.ifEmpty { "0" }
        val encodedId = encodeHex(photoId)
        val prefix = "${encodedId}_"
        val targetFile = File(storageDir, "$prefix$cleanHash$FILE_EXTENSION")

        mutex.withLock {
            if (!storageDir.exists() && !storageDir.mkdirs()) {
                return@withContext null
            }
            // Remove older recipe hashes for the same photoId so storage stays bounded.
            storageDir.listFiles { entry ->
                entry.isFile && entry.name.startsWith(prefix) && entry.name != targetFile.name
            }?.forEach { stale -> stale.delete() }

            val tempFile = File(storageDir, "${targetFile.name}.tmp")
            try {
                tempFile.outputStream().buffered().use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                        throw IOException("Failed to compress draft thumbnail")
                    }
                }
                if (targetFile.exists()) {
                    targetFile.delete()
                }
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                DraftThumbnailInfo(
                    filePath = targetFile.absolutePath,
                    recipeHash = cleanHash,
                )
            } catch (_: Exception) {
                tempFile.delete()
                null
            }
        }
    }

    override suspend fun deleteThumbnail(photoId: String) {
        if (photoId.isBlank()) return
        val prefix = "${encodeHex(photoId)}_"
        withContext(ioDispatcher) {
            mutex.withLock {
                if (!storageDir.exists()) return@withLock
                storageDir.listFiles { entry ->
                    entry.isFile && entry.name.startsWith(prefix)
                }?.forEach { file -> file.delete() }
            }
        }
    }

    override suspend fun pruneOrphans(activeDraftIds: Set<String>) {
        withContext(ioDispatcher) {
            mutex.withLock {
                if (!storageDir.exists()) return@withLock
                val files = storageDir.listFiles { entry ->
                    entry.isFile && (entry.name.endsWith(FILE_EXTENSION) || entry.name.endsWith(".tmp"))
                } ?: return@withLock

                for (file in files) {
                    if (file.name.endsWith(".tmp")) {
                        file.delete()
                        continue
                    }
                    val (photoId, _) = parseFilename(file.name) ?: run {
                        file.delete()
                        continue
                    }
                    if (photoId !in activeDraftIds) {
                        file.delete()
                    }
                }
            }
        }
    }

    private fun parseFilename(fileName: String): Pair<String, String>? {
        if (!fileName.endsWith(FILE_EXTENSION)) return null
        val stem = fileName.removeSuffix(FILE_EXTENSION)
        val sep = stem.lastIndexOf('_')
        if (sep <= 0 || sep >= stem.length - 1) return null
        val hex = stem.substring(0, sep)
        val hash = stem.substring(sep + 1)
        val photoId = decodeHex(hex) ?: return null
        return photoId to hash
    }

    private fun encodeHex(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        return buildString(bytes.size * 2) {
            for (byte in bytes) {
                val v = byte.toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
    }

    private fun decodeHex(hex: String): String? {
        if (hex.isEmpty() || hex.length % 2 != 0) return null
        val bytes = ByteArray(hex.length / 2)
        for (i in bytes.indices) {
            val hi = hex[i * 2].digitToIntOrNull(16) ?: return null
            val lo = hex[i * 2 + 1].digitToIntOrNull(16) ?: return null
            bytes[i] = ((hi shl 4) or lo).toByte()
        }
        return String(bytes, Charsets.UTF_8)
    }

    companion object {
        const val THUMBNAIL_MAX_EDGE_PX = 320
        private const val JPEG_QUALITY = 82
        private const val FILE_EXTENSION = ".jpg"
        private const val HEX_CHARS = "0123456789abcdef"
    }
}
