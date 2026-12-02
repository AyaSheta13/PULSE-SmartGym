package com.ayasheta.pulsesmartgym.core.model.history

import com.ayasheta.pulsesmartgym.core.model.common.DomainResult
import kotlinx.coroutines.flow.Flow

data class ExerciseNote(
    val id: String,
    val ownerProfileId: String,
    val exerciseKey: String,
    val sessionId: String? = null,
    val sessionTitleSnapshot: String? = null,
    val content: String,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

interface ExerciseNoteRepository {
    fun observeNotes(ownerId: String, exerciseKey: String): Flow<List<ExerciseNote>>

    suspend fun addNote(
        ownerId: String,
        exerciseKey: String,
        content: String,
        sessionId: String? = null,
        sessionTitleSnapshot: String? = null,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): DomainResult<ExerciseNote>

    suspend fun updateNote(
        ownerId: String,
        noteId: String,
        content: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): DomainResult<Unit>

    suspend fun deleteNote(
        ownerId: String,
        noteId: String,
    ): DomainResult<Unit>
}
