package com.craftexpress.app.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Immutable
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import com.craftexpress.app.editing.color.MediaFormatDetector
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

enum class ExternalLaunchMode {
    EDIT,
    SEND,
}

@Immutable
data class ExternalImageRequest(
    val requestId: Long,
    val sourceUriString: String,
    val mode: ExternalLaunchMode,
    val mimeType: String? = null,
)

/**
 * Extracts and safely spools incoming external `ACTION_EDIT` / `ACTION_SEND` image requests into
 * app-private scoped cache storage so temporary content permissions never fail across config changes.
 */
object ExternalIntentImporter {

    private const val EXTERNAL_IMPORTS_DIR = "external_imports"
    private const val MAX_SPOOL_BYTES = 150L * 1024L * 1024L
    private const val MAX_CACHED_IMPORTS = 6
    private const val BUFFER_BYTES = 32 * 1024
    private val requestCounter = AtomicLong(1L)

    fun nextRequestId(): Long = requestCounter.getAndIncrement()

    fun extractRequest(
        intent: Intent?,
        requestId: Long = nextRequestId(),
    ): ExternalImageRequest? {
        if (intent == null) return null
        val mode = when (intent.action) {
            Intent.ACTION_EDIT -> ExternalLaunchMode.EDIT
            Intent.ACTION_SEND -> ExternalLaunchMode.SEND
            else -> return null
        }

        val streamUri = IntentCompat.getParcelableExtra(
            intent,
            Intent.EXTRA_STREAM,
            Uri::class.java,
        )
        val clipUri = intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        val uri: Uri? = when (mode) {
            ExternalLaunchMode.EDIT -> intent.data ?: clipUri ?: streamUri
            ExternalLaunchMode.SEND -> streamUri ?: clipUri ?: intent.data
        }
        val uriString = uri?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val mimeType = intent.type
        if (mimeType != null &&
            mimeType != "*/*" &&
            !MediaFormatDetector.isSupportedImageSource(mimeType = mimeType, uriString = uriString)
        ) {
            return null
        }

        return ExternalImageRequest(
            requestId = requestId,
            sourceUriString = uriString,
            mode = mode,
            mimeType = mimeType,
        )
    }

    suspend fun prepareImportableUri(
        context: Context,
        request: ExternalImageRequest,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): String? = withContext(ioDispatcher) {
        val uri = runCatching { request.sourceUriString.toUri() }.getOrNull() ?: return@withContext null
        val resolver = context.contentResolver

        val displayName = resolveOpenableDisplayName(resolver, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: defaultImportFileName(request.mimeType)

        val resolvedMime = runCatching { resolver.getType(uri) }.getOrNull() ?: request.mimeType
        if (resolvedMime != null &&
            !MediaFormatDetector.isSupportedImageSource(
                mimeType = resolvedMime,
                displayName = displayName,
                uriString = request.sourceUriString,
            )
        ) {
            return@withContext null
        }

        val hasPersistablePermission = try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        } catch (_: SecurityException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        }

        if (hasPersistablePermission && uri.scheme == ContentResolver.SCHEME_CONTENT) {
            return@withContext uri.toString()
        }

        spoolStreamToCacheUri(context = context, resolver = resolver, sourceUri = uri, displayName = displayName)
    }

    private fun spoolStreamToCacheUri(
        context: Context,
        resolver: ContentResolver,
        sourceUri: Uri,
        displayName: String,
    ): String? {
        val importsDir = File(context.cacheDir, EXTERNAL_IMPORTS_DIR).apply { mkdirs() }
        pruneOldImports(importsDir)

        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(72).ifBlank { "import.jpg" }
        val targetFile = File(importsDir, "${System.currentTimeMillis()}_$safeName")

        return try {
            resolver.openInputStream(sourceUri)?.use { input ->
                targetFile.outputStream().buffered().use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    var totalCopied = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        totalCopied += read
                        if (totalCopied > MAX_SPOOL_BYTES) {
                            throw IOException("Imported file exceeds memory safety cap")
                        }
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            } ?: return null

            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                targetFile,
            ).toString()
        } catch (_: SecurityException) {
            targetFile.delete()
            null
        } catch (_: IOException) {
            targetFile.delete()
            null
        } catch (_: IllegalArgumentException) {
            targetFile.delete()
            null
        }
    }

    private fun resolveOpenableDisplayName(resolver: ContentResolver, uri: Uri): String? {
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) {
                    cursor.getString(idx)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun pruneOldImports(dir: File) {
        val files = dir.listFiles() ?: return
        if (files.size <= MAX_CACHED_IMPORTS) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_CACHED_IMPORTS)
            .forEach { runCatching { it.delete() } }
    }

    private fun defaultImportFileName(mimeType: String?): String = when {
        mimeType?.contains("dng", ignoreCase = true) == true -> "import.dng"
        mimeType?.contains("png", ignoreCase = true) == true -> "import.png"
        mimeType?.contains("webp", ignoreCase = true) == true -> "import.webp"
        mimeType?.contains("heic", ignoreCase = true) == true -> "import.heic"
        else -> "import.jpg"
    }
}
