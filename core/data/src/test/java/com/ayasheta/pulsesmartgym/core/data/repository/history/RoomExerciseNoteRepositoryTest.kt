package com.ayasheta.pulsesmartgym.core.data.repository.history

import com.ayasheta.pulsesmartgym.core.data.local.database.dao.ExerciseNoteDao
import com.ayasheta.pulsesmartgym.core.data.local.database.entity.ExerciseNoteEntity
import com.ayasheta.pulsesmartgym.core.model.common.DomainResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomExerciseNoteRepositoryTest {

    private class FakeExerciseNoteDao : ExerciseNoteDao {
        private val items = MutableStateFlow<List<ExerciseNoteEntity>>(emptyList())

        override fun observeNotesForExercise(ownerId: String, exerciseKey: String): Flow<List<ExerciseNoteEntity>> =
            items.map { list ->
                list.filter { it.ownerProfileId == ownerId && it.exerciseKey == exerciseKey }
                    .sortedByDescending { it.updatedAtEpochMs }
            }

        override suspend fun insert(note: ExerciseNoteEntity) {
            items.value = items.value.filterNot { it.id == note.id } + note
        }

        override suspend fun updateContent(
            ownerId: String,
            noteId: String,
            content: String,
            updatedAtEpochMs: Long,
        ): Int {
            var count = 0
            items.value = items.value.map {
                if (it.id == noteId && it.ownerProfileId == ownerId) {
                    count++
                    it.copy(content = content, updatedAtEpochMs = updatedAtEpochMs)
                } else {
                    it
                }
            }
            return count
        }

        override suspend fun deleteById(ownerId: String, noteId: String): Int {
            val before = items.value.size
            items.value = items.value.filterNot { it.id == noteId && it.ownerProfileId == ownerId }
            return before - items.value.size
        }
    }

    @Test
    fun repository_addUpdateDelete_rejectsBlankAndPersistsValidNotes() = runBlocking {
        val repo = RoomExerciseNoteRepository(FakeExerciseNoteDao())
        assertTrue(repo.addNote("u1", "ex_bicep_curl", "   ") is DomainResult.Failure)

        val added = (repo.addNote("u1", "ex_bicep_curl", "Control eccentric", "s1", "Upper", 1_000L) as DomainResult.Success).data
        assertEquals(1, repo.observeNotes("u1", "ex_bicep_curl").first().size)

        assertTrue(repo.updateNote("u1", added.id, "Increase weight next session", 2_000L) is DomainResult.Success)
        assertEquals("Increase weight next session", repo.observeNotes("u1", "ex_bicep_curl").first().first().content)

        assertTrue(repo.deleteNote("u1", added.id) is DomainResult.Success)
        assertTrue(repo.observeNotes("u1", "ex_bicep_curl").first().isEmpty())
    }
}
