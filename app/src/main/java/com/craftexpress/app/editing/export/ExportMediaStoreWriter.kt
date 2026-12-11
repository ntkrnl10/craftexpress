package com.craftexpress.app.editing.export

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException

internal class ExportMediaStoreWriter(
    private val context: Context,
) {
    suspend fun save(
        sourceFile: File,
        displayName: String,
        format: ExportFormat,
        dateTakenEpochMs: Long?,
        mimeTypeOverride: String? = null,
    ): Uri {
        val resolvedMimeType = mimeTypeOverride ?: format.mimeType
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaScopedMediaStore(sourceFile, displayName, resolvedMimeType, dateTakenEpochMs)
        } else {
            saveLegacyOrAppPictures(sourceFile, displayName, resolvedMimeType, dateTakenEpochMs)
        }
    }

    suspend fun createExternalResultUri(
        sourceFile: File,
        displayName: String,
    ): Uri {
        val exportCacheDir = File(context.cacheDir, EXTERNAL_EXPORTS_DIR).apply { mkdirs() }
        pruneOldExternalExports(exportCacheDir)
        val targetFile = File(exportCacheDir, displayName)
        copyLocalFile(sourceFile, targetFile)
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            targetFile,
        )
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun saveViaScopedMediaStore(
        sourceFile: File,
        displayName: String,
        mimeType: String,
        dateTakenEpochMs: Long?,
    ): Uri {
        val resolver = context.contentResolver
        val nowSeconds = System.currentTimeMillis() / 1000L
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ALBUM_DIR")
            put(MediaStore.Images.Media.IS_PENDING, 1)
            put(MediaStore.Images.Media.DATE_ADDED, nowSeconds)
            put(MediaStore.Images.Media.DATE_MODIFIED, nowSeconds)
            if (dateTakenEpochMs != null && dateTakenEpochMs > 0L) {
                put(MediaStore.Images.Media.DATE_TAKEN, dateTakenEpochMs)
            }
        }

        val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Unable to create MediaStore entry")

        try {
            copyFileToUri(sourceFile, itemUri)
            val publishValues = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(itemUri, publishValues, null, null)
            return itemUri
        } catch (e: CancellationException) {
            runCatching { resolver.delete(itemUri, null, null) }
            throw e
        } catch (e: Exception) {
            runCatching { resolver.delete(itemUri, null, null) }
            throw IOException("Failed writing exported image to MediaStore", e)
        }
    }

    private suspend fun saveLegacyOrAppPictures(
        sourceFile: File,
        displayName: String,
        mimeType: String,
        dateTakenEpochMs: Long?,
    ): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            if (dateTakenEpochMs != null && dateTakenEpochMs > 0L) {
                put(MediaStore.Images.Media.DATE_TAKEN, dateTakenEpochMs)
            }
        }

        val inserted = runCatching {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        }.getOrNull()

        if (inserted != null) {
            try {
                copyFileToUri(sourceFile, inserted)
                return inserted
            } catch (e: CancellationException) {
                runCatching { resolver.delete(inserted, null, null) }
                throw e
            } catch (_: Exception) {
                runCatching { resolver.delete(inserted, null, null) }
            }
        }

        // Fallback when WRITE_EXTERNAL_STORAGE is absent on API 26–28:
        // write into app-scoped Pictures/CraftExpress and expose via FileProvider.
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
        val outDir = File(baseDir, ALBUM_DIR).apply { mkdirs() }
        val targetFile = File(outDir, displayName)
        sourceFile.inputStream().use { input ->
            targetFile.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
            }
        }
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            targetFile,
        )
    }

    private suspend fun copyLocalFile(sourceFile: File, targetFile: File) {
        sourceFile.inputStream().use { input ->
            targetFile.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
        }
    }

    private fun pruneOldExternalExports(dir: File) {
        val files = dir.listFiles() ?: return
        if (files.size <= MAX_CACHED_EXTERNAL_EXPORTS) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_CACHED_EXTERNAL_EXPORTS)
            .forEach { runCatching { it.delete() } }
    }

    private suspend fun copyFileToUri(sourceFile: File, destinationUri: Uri) {
        context.contentResolver.openOutputStream(destinationUri, "w")?.use { output ->
            sourceFile.inputStream().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
        } ?: throw IOException("Unable to open output stream for $destinationUri")
    }

    internal companion object {
        const val ALBUM_DIR = "CraftExpress"
        const val EXPORT_RELATIVE_PATH = "Pictures/$ALBUM_DIR/"
        private const val EXTERNAL_EXPORTS_DIR = "external_exports"
        private const val MAX_CACHED_EXTERNAL_EXPORTS = 6
        private const val DEFAULT_BUFFER_SIZE = 32 * 1024
    }
}
