package com.ayasheta.pulsesmartgym.core.data.local.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.ayasheta.pulsesmartgym.core.data.local.database.entity.ExerciseNoteEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ExerciseNoteDao {
    @Query(
        """
        SELECT * FROM exercise_notes
        WHERE ownerProfileId = :ownerId AND exerciseKey = :exerciseKey
        ORDER BY updatedAtEpochMs DESC, createdAtEpochMs DESC
        """,
    )
    fun observeNotesForExercise(ownerId: String, exerciseKey: String): Flow<List<ExerciseNoteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(note: ExerciseNoteEntity)

    @Query(
        """
        UPDATE exercise_notes
        SET content = :content, updatedAtEpochMs = :updatedAtEpochMs
        WHERE id = :noteId AND ownerProfileId = :ownerId
        """,
    )
    suspend fun updateContent(
        ownerId: String,
        noteId: String,
        content: String,
        updatedAtEpochMs: Long,
    ): Int

    @Query(
        """
        DELETE FROM exercise_notes
        WHERE id = :noteId AND ownerProfileId = :ownerId
        """,
    )
    suspend fun deleteById(ownerId: String, noteId: String): Int
}
