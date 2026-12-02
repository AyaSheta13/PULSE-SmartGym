package com.ayasheta.pulsesmartgym.core.data.repository.history

import com.ayasheta.pulsesmartgym.core.data.local.database.dao.ExerciseNoteDao
import com.ayasheta.pulsesmartgym.core.data.local.database.entity.ExerciseNoteEntity
import com.ayasheta.pulsesmartgym.core.model.common.DataError
import com.ayasheta.pulsesmartgym.core.model.common.DomainResult
import com.ayasheta.pulsesmartgym.core.model.history.ExerciseNote
import com.ayasheta.pulsesmartgym.core.model.history.ExerciseNoteRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

class RoomExerciseNoteRepository(
    private val exerciseNoteDao: ExerciseNoteDao,
) : ExerciseNoteRepository {

    override fun observeNotes(ownerId: String, exerciseKey: String): Flow<List<ExerciseNote>> =
        exerciseNoteDao.observeNotesForExercise(ownerId, exerciseKey).map { entities ->
            entities.map { entity ->
                ExerciseNote(
                    id = entity.id,
                    ownerProfileId = entity.ownerProfileId,
                    exerciseKey = entity.exerciseKey,
                    sessionId = entity.sessionId,
                    sessionTitleSnapshot = entity.sessionTitleSnapshot,
                    content = entity.content,
                    createdAtEpochMs = entity.createdAtEpochMs,
                    updatedAtEpochMs = entity.updatedAtEpochMs,
                )
            }
        }

    override suspend fun addNote(
        ownerId: String,
        exerciseKey: String,
        content: String,
        sessionId: String?,
        sessionTitleSnapshot: String?,
        nowEpochMs: Long,
    ): DomainResult<ExerciseNote> {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) {
            return DomainResult.Failure(DataError.ValidationError("Note cannot be empty."))
        }
        val entity = ExerciseNoteEntity(
            id = "note_${UUID.randomUUID()}",
            ownerProfileId = ownerId,
            exerciseKey = exerciseKey,
            sessionId = sessionId,
            sessionTitleSnapshot = sessionTitleSnapshot,
            content = trimmed,
            createdAtEpochMs = nowEpochMs,
            updatedAtEpochMs = nowEpochMs,
        )
        exerciseNoteDao.insert(entity)
        return DomainResult.Success(
            ExerciseNote(
                id = entity.id,
                ownerProfileId = entity.ownerProfileId,
                exerciseKey = entity.exerciseKey,
                sessionId = entity.sessionId,
                sessionTitleSnapshot = entity.sessionTitleSnapshot,
                content = entity.content,
                createdAtEpochMs = entity.createdAtEpochMs,
                updatedAtEpochMs = entity.updatedAtEpochMs,
            ),
        )
    }

    override suspend fun updateNote(
        ownerId: String,
        noteId: String,
        content: String,
        nowEpochMs: Long,
    ): DomainResult<Unit> {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) {
            return DomainResult.Failure(DataError.ValidationError("Note cannot be empty."))
        }
        val updated = exerciseNoteDao.updateContent(
            ownerId = ownerId,
            noteId = noteId,
            content = trimmed,
            updatedAtEpochMs = nowEpochMs,
        )
        return if (updated > 0) {
            DomainResult.Success(Unit)
        } else {
            DomainResult.Failure(DataError.NotFound("Exercise note not found."))
        }
    }

    override suspend fun deleteNote(ownerId: String, noteId: String): DomainResult<Unit> {
        val deleted = exerciseNoteDao.deleteById(ownerId, noteId)
        return if (deleted > 0) {
            DomainResult.Success(Unit)
        } else {
            DomainResult.Failure(DataError.NotFound("Exercise note not found."))
        }
    }
}
