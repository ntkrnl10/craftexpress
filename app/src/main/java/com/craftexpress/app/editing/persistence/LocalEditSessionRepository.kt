package com.craftexpress.app.editing.persistence

import com.craftexpress.app.editing.model.EditingSession
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class LocalEditSessionRepository(
    private val storageDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : EditSessionRepository {

    private val mutex = Mutex()

    override suspend fun getSession(photoId: String): EditingSession? = withContext(ioDispatcher) {
        require(photoId.isNotBlank()) { "photoId must not be blank" }
        mutex.withLock {
            val file = sessionFileFor(photoId)
            if (!file.exists()) return@withLock null
            try {
                val raw = file.readText(Charsets.UTF_8)
                EditSessionSerializer.deserialize(raw)
            } catch (e: Exception) {
                throw EditSessionStorageException(
                    "Failed to read editing session for '$photoId'",
                    e,
                )
            }
        }
    }

    override suspend fun saveSession(session: EditingSession) {
        require(session.photoId.isNotBlank()) { "photoId must not be blank" }
        withContext(ioDispatcher) {
            mutex.withLock {
                val file = sessionFileFor(session.photoId)
                if (session.adjustments.isDefault) {
                    if (file.exists() && !file.delete()) {
                        throw EditSessionStorageException(
                            "Failed to delete default editing session for '${session.photoId}'",
                        )
                    }
                    return@withLock
                }

                if (!storageDir.exists() && !storageDir.mkdirs()) {
                    throw EditSessionStorageException(
                        "Failed to create edit session directory '${storageDir.absolutePath}'",
                    )
                }

                val payload = EditSessionSerializer.serialize(session)
                val tempFile = File(storageDir, "${file.name}.tmp")
                try {
                    tempFile.writeText(payload, Charsets.UTF_8)
                    if (file.exists() && !file.delete()) {
                        tempFile.delete()
                        throw IOException("Could not replace existing session file '${file.name}'")
                    }
                    if (!tempFile.renameTo(file)) {
                        file.writeText(payload, Charsets.UTF_8)
                        tempFile.delete()
                    }
                } catch (e: IOException) {
                    tempFile.delete()
                    throw EditSessionStorageException(
                        "Failed to save editing session for '${session.photoId}'",
                        e,
                    )
                }
            }
        }
    }

    override suspend fun deleteSession(photoId: String) {
        require(photoId.isNotBlank()) { "photoId must not be blank" }
        withContext(ioDispatcher) {
            mutex.withLock {
                val file = sessionFileFor(photoId)
                if (file.exists() && !file.delete()) {
                    throw EditSessionStorageException(
                        "Failed to delete editing session for '$photoId'",
                    )
                }
            }
        }
    }

    override suspend fun getEditedPhotoIds(): Set<String> = withContext(ioDispatcher) {
        mutex.withLock {
            if (!storageDir.exists()) return@withLock emptySet()
            val files = storageDir.listFiles { entry ->
                entry.isFile && entry.name.endsWith(FILE_EXTENSION)
            } ?: return@withLock emptySet()

            buildSet {
                for (file in files) {
                    val photoId = decodeFilename(file.name) ?: continue
                    add(photoId)
                }
            }
        }
    }

    private fun sessionFileFor(photoId: String): File =
        File(storageDir, encodeFilename(photoId))

    private fun encodeFilename(photoId: String): String {
        val bytes = photoId.toByteArray(Charsets.UTF_8)
        val hex = buildString(bytes.size * 2) {
            for (byte in bytes) {
                val value = byte.toInt() and 0xFF
                append(HEX_CHARS[value ushr 4])
                append(HEX_CHARS[value and 0x0F])
            }
        }
        return "$hex$FILE_EXTENSION"
    }

    private fun decodeFilename(fileName: String): String? {
        if (!fileName.endsWith(FILE_EXTENSION)) return null
        val hex = fileName.removeSuffix(FILE_EXTENSION)
        if (hex.isEmpty() || hex.length % 2 != 0) return null
        val bytes = ByteArray(hex.length / 2)
        for (i in bytes.indices) {
            val hi = hex[i * 2].digitToIntOrNull(16) ?: return null
            val lo = hex[i * 2 + 1].digitToIntOrNull(16) ?: return null
            bytes[i] = ((hi shl 4) or lo).toByte()
        }
        return String(bytes, Charsets.UTF_8)
    }

    private companion object {
        const val FILE_EXTENSION = ".json"
        const val HEX_CHARS = "0123456789abcdef"
    }
}
