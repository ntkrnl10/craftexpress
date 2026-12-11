package com.craftexpress.app.editing.persistence

import com.craftexpress.app.editing.model.EditingSession

interface EditSessionRepository {
    suspend fun getSession(photoId: String): EditingSession?
    suspend fun saveSession(session: EditingSession)
    suspend fun deleteSession(photoId: String)
    suspend fun getEditedPhotoIds(): Set<String>
}

class EditSessionStorageException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
