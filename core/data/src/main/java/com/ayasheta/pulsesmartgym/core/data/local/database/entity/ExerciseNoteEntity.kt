package com.ayasheta.pulsesmartgym.core.data.local.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "exercise_notes",
    indices = [
        Index(value = ["ownerProfileId", "exerciseKey"]),
    ],
)
data class ExerciseNoteEntity(
    @PrimaryKey val id: String,
    val ownerProfileId: String,
    val exerciseKey: String,
    val sessionId: String?,
    val sessionTitleSnapshot: String?,
    val content: String,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)
