package com.craftexpress.app.data

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import androidx.core.net.toUri
import com.craftexpress.app.data.model.ImportResult
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.data.model.PhotoExifDetails
import com.craftexpress.app.editing.color.DynamicRangeType
import com.craftexpress.app.editing.color.MediaFormatDetector
import com.craftexpress.app.editing.export.ExportMediaStoreWriter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

class LocalPhotoLibraryRepository(
    private val context: Context,
    private val metadataReader: PhotoMetadataReader,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : PhotoLibraryRepository {

    private val mutex = Mutex()
    private val indexFile = File(context.filesDir, INDEX_FILE_NAME)
    private val metadataCache = LinkedHashMap<MetadataCacheKey, CachedPhotoMetadata>()
    @Volatile
    private var libraryLoadedFromDisk = false

    private val _photos = MutableStateFlow<List<LibraryPhoto>>(emptyList())
    override val photos: StateFlow<List<LibraryPhoto>> = _photos.asStateFlow()

    override suspend fun loadLibrary() {
        val diskPhotos = withContext(ioDispatcher) {
            mutex.withLock {
                val (loadedPhotos, loadedCache) = readIndexFromDisk()
                metadataCache.clear()
                metadataCache.putAll(loadedCache)
                indexPhotosIntoCacheLocked(loadedPhotos)
                libraryLoadedFromDisk = true
                loadedPhotos
            }
        }
        // Emit persisted index immediately so library renders without waiting for eMMC/MediaStore diff-scans.
        _photos.value = diskPhotos

        val mergedAfterScan = withContext(ioDispatcher) {
            val existingByUri = diskPhotos.associateBy { it.uri }
            val cacheSnapshot = mutex.withLock { HashMap(metadataCache) }
            val discoveredExports = discoverCraftExpressExports(
                existingByUri = existingByUri,
                cacheSnapshot = cacheSnapshot,
            )
            if (discoveredExports.isEmpty()) {
                return@withContext null
            }
            mutex.withLock {
                val current = _photos.value
                val currentUris = current.mapTo(HashSet(current.size)) { it.uri }
                val newOnes = discoveredExports.filter { it.uri !in currentUris }
                if (newOnes.isEmpty()) {
                    null
                } else {
                    indexPhotosIntoCacheLocked(newOnes)
                    (newOnes + current).sortedByDescending { it.dateAddedEpochMs }.also { merged ->
                        runCatching { writeIndexAtomicallyLocked(merged) }
                    }
                }
            }
        }
        if (mergedAfterScan != null) {
            _photos.value = mergedAfterScan
        }
    }

    override suspend fun importPhotos(uriStrings: List<String>): ImportResult {
        if (uriStrings.isEmpty()) {
            return ImportResult(importedCount = 0, duplicateCount = 0, failedCount = 0)
        }

        val currentPhotos = _photos.value
        val existingUris = currentPhotos.mapTo(HashSet(currentPhotos.size)) { it.uri }

        val newlyImported = mutableListOf<LibraryPhoto>()
        var duplicateCount = 0
        var failedCount = 0
        var timestamp = System.currentTimeMillis()

        for (uriString in uriStrings) {
            if (!existingUris.add(uriString)) {
                duplicateCount++
                continue
            }

            takePersistableReadPermissionIfAvailable(uriString)

            val metadata = metadataReader.readBasicMetadata(uriString)
            if (metadata == null) {
                failedCount++
                existingUris.remove(uriString)
                continue
            }

            newlyImported += LibraryPhoto(
                id = UUID.randomUUID().toString(),
                uri = uriString,
                displayName = metadata.displayName,
                mimeType = metadata.mimeType,
                width = metadata.width,
                height = metadata.height,
                sizeBytes = metadata.sizeBytes,
                dateTakenEpochMs = metadata.dateTakenEpochMs,
                dateAddedEpochMs = timestamp++,
                dateModifiedEpochMs = metadata.dateModifiedEpochMs,
                bucketId = metadata.bucketId,
                bucketDisplayName = metadata.bucketDisplayName,
                relativePath = metadata.relativePath,
                isRawDng = metadata.isRawDng,
                dynamicRange = metadata.dynamicRange,
            )
        }

        if (newlyImported.isNotEmpty()) {
            withContext(ioDispatcher) {
                mutex.withLock {
                    indexPhotosIntoCacheLocked(newlyImported)
                    val updated = (newlyImported.asReversed() + _photos.value)
                        .sortedByDescending { it.dateAddedEpochMs }
                    writeIndexAtomicallyLocked(updated)
                    _photos.value = updated
                }
            }
        }

        return ImportResult(
            importedCount = newlyImported.size,
            duplicateCount = duplicateCount,
            failedCount = failedCount,
        )
    }

    override suspend fun importExternalPhoto(uriString: String): LibraryPhoto? {
        if (uriString.isBlank()) return null
        val existing = _photos.value.firstOrNull { it.uri == uriString }
        if (existing != null) return existing

        takePersistableReadPermissionIfAvailable(uriString)
        val metadata = metadataReader.readBasicMetadata(uriString) ?: return null
        val created = LibraryPhoto(
            id = UUID.randomUUID().toString(),
            uri = uriString,
            displayName = metadata.displayName,
            mimeType = metadata.mimeType,
            width = metadata.width,
            height = metadata.height,
            sizeBytes = metadata.sizeBytes,
            dateTakenEpochMs = metadata.dateTakenEpochMs,
            dateAddedEpochMs = System.currentTimeMillis(),
            dateModifiedEpochMs = metadata.dateModifiedEpochMs,
            bucketId = metadata.bucketId,
            bucketDisplayName = metadata.bucketDisplayName,
            relativePath = metadata.relativePath,
            isRawDng = metadata.isRawDng,
            dynamicRange = metadata.dynamicRange,
        )
        return withContext(ioDispatcher) {
            mutex.withLock {
                val baseList = if (libraryLoadedFromDisk) {
                    _photos.value
                } else {
                    libraryLoadedFromDisk = true
                    runCatching {
                        val (diskPhotos, loadedCache) = readIndexFromDisk()
                        metadataCache.clear()
                        metadataCache.putAll(loadedCache)
                        indexPhotosIntoCacheLocked(diskPhotos)
                        diskPhotos
                    }.getOrDefault(_photos.value)
                }
                val currentExisting = baseList.firstOrNull { it.uri == uriString }
                if (currentExisting != null) {
                    if (_photos.value !== baseList) {
                        _photos.value = baseList
                    }
                    return@withLock currentExisting
                }
                indexPhotosIntoCacheLocked(listOf(created))
                val updated = (listOf(created) + baseList).sortedByDescending { it.dateAddedEpochMs }
                writeIndexAtomicallyLocked(updated)
                _photos.value = updated
                created
            }
        }
    }

    override suspend fun registerExportedPhoto(
        uriString: String,
        displayName: String,
        mimeType: String,
        width: Int,
        height: Int,
        sizeBytes: Long?,
        dateTakenEpochMs: Long?,
        sourcePhotoId: String,
    ): LibraryPhoto = registerExportedPhoto(
        uriString = uriString,
        displayName = displayName,
        mimeType = mimeType,
        width = width,
        height = height,
        sizeBytes = sizeBytes,
        dateTakenEpochMs = dateTakenEpochMs,
        sourcePhotoId = sourcePhotoId,
        dynamicRange = DynamicRangeType.SDR_8BIT,
    )

    override suspend fun registerExportedPhoto(
        uriString: String,
        displayName: String,
        mimeType: String,
        width: Int,
        height: Int,
        sizeBytes: Long?,
        dateTakenEpochMs: Long?,
        sourcePhotoId: String,
        dynamicRange: DynamicRangeType,
    ): LibraryPhoto {
        return withContext(ioDispatcher) {
            mutex.withLock {
                val current = _photos.value
                val existing = current.firstOrNull { it.uri == uriString }
                if (existing != null) return@withLock existing

                val now = System.currentTimeMillis()
                val exported = LibraryPhoto(
                    id = UUID.randomUUID().toString(),
                    uri = uriString,
                    displayName = displayName,
                    mimeType = mimeType,
                    width = width,
                    height = height,
                    sizeBytes = sizeBytes,
                    dateTakenEpochMs = dateTakenEpochMs,
                    dateAddedEpochMs = now,
                    isExportedCopy = true,
                    sourcePhotoId = sourcePhotoId,
                    dateModifiedEpochMs = now,
                    bucketId = EXPORTED_BUCKET_ID,
                    bucketDisplayName = ExportMediaStoreWriter.ALBUM_DIR,
                    relativePath = ExportMediaStoreWriter.EXPORT_RELATIVE_PATH,
                    isRawDng = MediaFormatDetector.isDngSource(mimeType = mimeType, displayName = displayName, uriString = uriString),
                    dynamicRange = dynamicRange,
                )
                indexPhotosIntoCacheLocked(listOf(exported))
                val updated = (listOf(exported) + current)
                    .sortedByDescending { it.dateAddedEpochMs }
                writeIndexAtomicallyLocked(updated)
                _photos.value = updated
                exported
            }
        }
    }

    override suspend fun removePhoto(photoId: String): LibraryPhoto? {
        return withContext(ioDispatcher) {
            mutex.withLock {
                val current = _photos.value
                val target = current.firstOrNull { it.id == photoId } ?: return@withLock null
                val updated = current.filterNot { it.id == photoId }
                writeIndexAtomicallyLocked(updated)
                _photos.value = updated
                target
            }
        }
    }

    override suspend fun restorePhoto(photo: LibraryPhoto) {
        withContext(ioDispatcher) {
            mutex.withLock {
                val current = _photos.value
                if (current.any { it.id == photo.id || it.uri == photo.uri }) return@withLock
                indexPhotosIntoCacheLocked(listOf(photo))
                val updated = (current + photo).sortedByDescending { it.dateAddedEpochMs }
                writeIndexAtomicallyLocked(updated)
                _photos.value = updated
            }
        }
    }

    override suspend fun readPhotoDetails(photo: LibraryPhoto): PhotoExifDetails =
        metadataReader.readExifDetails(photo)

    override suspend fun isPhotoReadable(uriString: String): Boolean =
        metadataReader.isReadable(uriString)

    private fun takePersistableReadPermissionIfAvailable(uriString: String) {
        runCatching {
            val uri = uriString.toUri()
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    private fun readIndexFromDisk(): Pair<List<LibraryPhoto>, Map<MetadataCacheKey, CachedPhotoMetadata>> {
        if (!indexFile.exists()) return emptyList<LibraryPhoto>() to emptyMap()
        val raw = indexFile.readText(Charsets.UTF_8)
        if (raw.isBlank()) return emptyList<LibraryPhoto>() to emptyMap()

        val root = JSONObject(raw)
        val array = root.optJSONArray(KEY_PHOTOS) ?: return emptyList<LibraryPhoto>() to emptyMap()
        val items = ArrayList<LibraryPhoto>(array.length())

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString(KEY_ID).takeIf { it.isNotBlank() } ?: continue
            val uri = obj.optString(KEY_URI).takeIf { it.isNotBlank() } ?: continue
            val displayName = obj.optString(KEY_DISPLAY_NAME).takeIf { it.isNotBlank() } ?: "Untitled"
            val mimeType = obj.optNullableString(KEY_MIME_TYPE)
            val isRawDng = obj.optBoolean(
                KEY_IS_RAW_DNG,
                MediaFormatDetector.isDngSource(mimeType = mimeType, displayName = displayName, uriString = uri),
            )
            val dynamicRange = DynamicRangeType.fromStorageName(obj.optNullableString(KEY_DYNAMIC_RANGE))

            items += LibraryPhoto(
                id = id,
                uri = uri,
                displayName = displayName,
                mimeType = mimeType,
                width = obj.optPositiveInt(KEY_WIDTH),
                height = obj.optPositiveInt(KEY_HEIGHT),
                sizeBytes = obj.optPositiveLong(KEY_SIZE_BYTES),
                dateTakenEpochMs = obj.optPositiveLong(KEY_DATE_TAKEN),
                dateAddedEpochMs = obj.optLong(KEY_DATE_ADDED, 0L),
                isExportedCopy = obj.optBoolean(KEY_IS_EXPORTED_COPY, false),
                sourcePhotoId = obj.optNullableString(KEY_SOURCE_PHOTO_ID),
                dateModifiedEpochMs = obj.optPositiveLong(KEY_DATE_MODIFIED),
                bucketId = obj.optNullableString(KEY_BUCKET_ID),
                bucketDisplayName = obj.optNullableString(KEY_BUCKET_DISPLAY_NAME),
                relativePath = obj.optNullableString(KEY_RELATIVE_PATH),
                isRawDng = isRawDng,
                dynamicRange = dynamicRange,
            )
        }

        val cacheMap = LinkedHashMap<MetadataCacheKey, CachedPhotoMetadata>()
        val cacheArray = root.optJSONArray(KEY_METADATA_CACHE)
        if (cacheArray != null) {
            for (i in 0 until cacheArray.length()) {
                val obj = cacheArray.optJSONObject(i) ?: continue
                val mediaId = obj.optPositiveLong(KEY_CACHE_MEDIA_ID) ?: continue
                val key = MetadataCacheKey(
                    mediaStoreId = mediaId,
                    dateModifiedEpochMs = obj.optPositiveLong(KEY_DATE_MODIFIED),
                    sizeBytes = obj.optPositiveLong(KEY_SIZE_BYTES),
                )
                cacheMap[key] = CachedPhotoMetadata(
                    key = key,
                    width = obj.optPositiveInt(KEY_WIDTH),
                    height = obj.optPositiveInt(KEY_HEIGHT),
                    isRawDng = obj.optBoolean(KEY_IS_RAW_DNG, false),
                    dynamicRange = DynamicRangeType.fromStorageName(obj.optNullableString(KEY_DYNAMIC_RANGE)),
                    dateTakenEpochMs = obj.optPositiveLong(KEY_DATE_TAKEN),
                )
            }
        }
        return items.sortedByDescending { it.dateAddedEpochMs } to cacheMap
    }

    private fun indexPhotosIntoCacheLocked(photos: List<LibraryPhoto>) {
        for (photo in photos) {
            val mediaId = extractMediaStoreId(photo.uri) ?: continue
            val key = MetadataCacheKey(
                mediaStoreId = mediaId,
                dateModifiedEpochMs = photo.dateModifiedEpochMs,
                sizeBytes = photo.sizeBytes,
            )
            metadataCache[key] = CachedPhotoMetadata(
                key = key,
                width = photo.width,
                height = photo.height,
                isRawDng = photo.isRawDng,
                dynamicRange = photo.dynamicRange,
                dateTakenEpochMs = photo.dateTakenEpochMs,
            )
        }
        while (metadataCache.size > MAX_METADATA_CACHE_ENTRIES) {
            val eldestKey = metadataCache.keys.firstOrNull() ?: break
            metadataCache.remove(eldestKey)
        }
    }

    private fun writeIndexAtomicallyLocked(photos: List<LibraryPhoto>) {
        val parent = indexFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }

        val array = JSONArray()
        photos.forEach { photo ->
            val obj = JSONObject().apply {
                put(KEY_ID, photo.id)
                put(KEY_URI, photo.uri)
                put(KEY_DISPLAY_NAME, photo.displayName)
                put(KEY_MIME_TYPE, photo.mimeType)
                put(KEY_WIDTH, photo.width)
                put(KEY_HEIGHT, photo.height)
                put(KEY_SIZE_BYTES, photo.sizeBytes)
                put(KEY_DATE_TAKEN, photo.dateTakenEpochMs)
                put(KEY_DATE_ADDED, photo.dateAddedEpochMs)
                put(KEY_IS_EXPORTED_COPY, photo.isExportedCopy)
                put(KEY_SOURCE_PHOTO_ID, photo.sourcePhotoId)
                put(KEY_DATE_MODIFIED, photo.dateModifiedEpochMs)
                put(KEY_BUCKET_ID, photo.bucketId)
                put(KEY_BUCKET_DISPLAY_NAME, photo.bucketDisplayName)
                put(KEY_RELATIVE_PATH, photo.relativePath)
                put(KEY_IS_RAW_DNG, photo.isRawDng)
                put(KEY_DYNAMIC_RANGE, photo.dynamicRange.name)
            }
            array.put(obj)
        }

        val cacheArray = JSONArray()
        metadataCache.values.forEach { cached ->
            val obj = JSONObject().apply {
                put(KEY_CACHE_MEDIA_ID, cached.key.mediaStoreId)
                put(KEY_DATE_MODIFIED, cached.key.dateModifiedEpochMs)
                put(KEY_SIZE_BYTES, cached.key.sizeBytes)
                put(KEY_WIDTH, cached.width)
                put(KEY_HEIGHT, cached.height)
                put(KEY_IS_RAW_DNG, cached.isRawDng)
                put(KEY_DYNAMIC_RANGE, cached.dynamicRange.name)
                put(KEY_DATE_TAKEN, cached.dateTakenEpochMs)
            }
            cacheArray.put(obj)
        }

        val root = JSONObject().apply {
            put(KEY_VERSION, INDEX_SCHEMA_VERSION)
            put(KEY_PHOTOS, array)
            put(KEY_METADATA_CACHE, cacheArray)
        }

        val tempFile = File(indexFile.parentFile, "$INDEX_FILE_NAME.tmp")
        tempFile.writeText(root.toString(), Charsets.UTF_8)
        if (indexFile.exists() && !indexFile.delete()) {
            tempFile.delete()
            throw IOException("Failed to replace existing library index")
        }
        if (!tempFile.renameTo(indexFile)) {
            // Fallback write directly if rename across filesystems/locks failed.
            indexFile.writeText(root.toString(), Charsets.UTF_8)
            tempFile.delete()
        }
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotBlank() } else null

    private fun JSONObject.optPositiveInt(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key, -1).takeIf { it > 0 } else null

    private fun JSONObject.optPositiveLong(key: String): Long? =
        if (has(key) && !isNull(key)) optLong(key, -1L).takeIf { it > 0L } else null

    private fun discoverCraftExpressExports(
        existingByUri: Map<String, LibraryPhoto>,
        cacheSnapshot: Map<MetadataCacheKey, CachedPhotoMetadata>,
    ): List<LibraryPhoto> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        return runCatching {
            val resolver = context.contentResolver
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.WIDTH,
                MediaStore.Images.Media.HEIGHT,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.BUCKET_ID,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Images.Media.RELATIVE_PATH,
            )
            val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Images.Media.IS_PENDING} = 0"
            val selectionArgs = arrayOf("${ExportMediaStoreWriter.EXPORT_RELATIVE_PATH}%")
            val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"
            val result = mutableListOf<LibraryPhoto>()
            resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
                val wCol = cursor.getColumnIndex(MediaStore.Images.Media.WIDTH)
                val hCol = cursor.getColumnIndex(MediaStore.Images.Media.HEIGHT)
                val sizeCol = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                val takenCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                val addedCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val modCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                val bIdCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)
                val bNameCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val relCol = cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)

                while (cursor.moveToNext()) {
                    val mediaId = if (idCol >= 0) cursor.getLong(idCol) else continue
                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        mediaId,
                    ).toString()
                    val sizeBytes = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol).takeIf { it > 0L } else null
                    val modSec = if (modCol >= 0 && !cursor.isNull(modCol)) cursor.getLong(modCol).takeIf { it > 0L } else null
                    val modMs = modSec?.let { if (it < 10_000_000_000L) it * 1000L else it }

                    val existing = existingByUri[contentUri]
                    if (existing != null &&
                        existing.dateModifiedEpochMs == modMs &&
                        existing.sizeBytes == sizeBytes
                    ) {
                        // Already indexed and unchanged on eMMC; skip completely.
                        continue
                    }

                    val cacheKey = MetadataCacheKey(
                        mediaStoreId = mediaId,
                        dateModifiedEpochMs = modMs,
                        sizeBytes = sizeBytes,
                    )
                    val cachedMeta = cacheSnapshot[cacheKey]
                    val displayName = if (nameCol >= 0 && !cursor.isNull(nameCol)) {
                        cursor.getString(nameCol).takeIf { it.isNotBlank() } ?: "Exported"
                    } else {
                        "Exported"
                    }
                    val mimeType = if (mimeCol >= 0 && !cursor.isNull(mimeCol)) cursor.getString(mimeCol) else null
                    val addedSec = if (addedCol >= 0 && !cursor.isNull(addedCol)) cursor.getLong(addedCol) else 0L
                    val addedMs = if (addedSec in 1L until 10_000_000_000L) addedSec * 1000L else addedSec
                    val mediaWidth = if (wCol >= 0 && !cursor.isNull(wCol)) cursor.getInt(wCol).takeIf { it > 0 } else null
                    val mediaHeight = if (hCol >= 0 && !cursor.isNull(hCol)) cursor.getInt(hCol).takeIf { it > 0 } else null
                    val mediaDateTaken = if (takenCol >= 0 && !cursor.isNull(takenCol)) cursor.getLong(takenCol).takeIf { it > 0L } else null
                    val isRawDng = cachedMeta?.isRawDng
                        ?: MediaFormatDetector.isDngSource(mimeType = mimeType, displayName = displayName, uriString = contentUri)

                    result += LibraryPhoto(
                        id = UUID.randomUUID().toString(),
                        uri = contentUri,
                        displayName = displayName,
                        mimeType = mimeType,
                        width = mediaWidth ?: cachedMeta?.width,
                        height = mediaHeight ?: cachedMeta?.height,
                        sizeBytes = sizeBytes,
                        dateTakenEpochMs = mediaDateTaken ?: cachedMeta?.dateTakenEpochMs,
                        dateAddedEpochMs = addedMs,
                        isExportedCopy = true,
                        sourcePhotoId = null,
                        dateModifiedEpochMs = modMs,
                        bucketId = if (bIdCol >= 0 && !cursor.isNull(bIdCol)) cursor.getString(bIdCol) else EXPORTED_BUCKET_ID,
                        bucketDisplayName = if (bNameCol >= 0 && !cursor.isNull(bNameCol)) cursor.getString(bNameCol) else ExportMediaStoreWriter.ALBUM_DIR,
                        relativePath = if (relCol >= 0 && !cursor.isNull(relCol)) cursor.getString(relCol) else ExportMediaStoreWriter.EXPORT_RELATIVE_PATH,
                        isRawDng = isRawDng,
                        dynamicRange = cachedMeta?.dynamicRange ?: DynamicRangeType.SDR_8BIT,
                    )
                }
            }
            result
        }.getOrDefault(emptyList())
    }

    internal data class MetadataCacheKey(
        val mediaStoreId: Long,
        val dateModifiedEpochMs: Long?,
        val sizeBytes: Long?,
    )

    internal data class CachedPhotoMetadata(
        val key: MetadataCacheKey,
        val width: Int?,
        val height: Int?,
        val isRawDng: Boolean,
        val dynamicRange: DynamicRangeType,
        val dateTakenEpochMs: Long?,
    )

    internal companion object {
        const val INDEX_FILE_NAME = "craftexpress_library.json"
        const val INDEX_SCHEMA_VERSION = 1
        const val MAX_METADATA_CACHE_ENTRIES = 2000
        const val KEY_VERSION = "version"
        const val KEY_PHOTOS = "photos"
        const val KEY_METADATA_CACHE = "metadataCache"
        const val KEY_CACHE_MEDIA_ID = "mediaStoreId"
        const val KEY_ID = "id"
        const val KEY_URI = "uri"
        const val KEY_DISPLAY_NAME = "displayName"
        const val KEY_MIME_TYPE = "mimeType"
        const val KEY_WIDTH = "width"
        const val KEY_HEIGHT = "height"
        const val KEY_SIZE_BYTES = "sizeBytes"
        const val KEY_DATE_TAKEN = "dateTakenEpochMs"
        const val KEY_DATE_ADDED = "dateAddedEpochMs"
        const val KEY_IS_EXPORTED_COPY = "isExportedCopy"
        const val KEY_SOURCE_PHOTO_ID = "sourcePhotoId"
        const val KEY_DATE_MODIFIED = "dateModifiedEpochMs"
        const val KEY_BUCKET_ID = "bucketId"
        const val KEY_BUCKET_DISPLAY_NAME = "bucketDisplayName"
        const val KEY_RELATIVE_PATH = "relativePath"
        const val KEY_IS_RAW_DNG = "isRawDng"
        const val KEY_DYNAMIC_RANGE = "dynamicRange"
        const val EXPORTED_BUCKET_ID = "craftexpress_exported"

        internal fun extractMediaStoreId(uriString: String): Long? {
            if (!uriString.startsWith("content://media/", ignoreCase = true)) return null
            val lastSegment = uriString.substringBefore('?').substringAfterLast('/')
            return lastSegment.toLongOrNull()?.takeIf { it > 0L }
        }
    }
}
