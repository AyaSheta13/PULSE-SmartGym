package com.ayasheta.pulsesmartgym.core.data.local.database

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayasheta.pulsesmartgym.core.data.repository.history.RoomExerciseNoteRepository
import com.ayasheta.pulsesmartgym.core.model.common.DomainResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExerciseNoteMigrationTest {

    @Test
    fun migration8To9_createsExerciseNotesTable_withoutLosingExistingData(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_8_9_test_${System.nanoTime()}.db"

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(8) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            db.execSQL(
                                "CREATE TABLE IF NOT EXISTS `user_profiles` (`ownerId` TEXT NOT NULL, `fullName` TEXT NOT NULL, `gender` TEXT NOT NULL, `age` INTEGER NOT NULL, `heightCm` INTEGER NOT NULL, `weightKg` REAL NOT NULL, `measurementUnit` TEXT NOT NULL, `fitnessGoal` TEXT NOT NULL, `experienceLevel` TEXT NOT NULL, `weeklyWorkouts` INTEGER NOT NULL, `setupCompleted` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`ownerId`))",
                            )
                            db.execSQL(
                                "INSERT INTO `user_profiles` VALUES ('u1','Test','OTHER',25,175,70.0,'KG','STRENGTH','INTERMEDIATE',4,1,1000)",
                            )
                        }

                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    },
                )
                .build(),
        )
        helper.writableDatabase.use { db ->
            PulseDatabase.MIGRATION_8_9.migrate(db)
            db.query("SELECT fullName FROM user_profiles WHERE ownerId = 'u1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Test", cursor.getString(0))
            }
            db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='exercise_notes'").use { cursor ->
                assertTrue(cursor.moveToFirst())
            }
        }
        context.deleteDatabase(dbName)
    }

    @Test
    fun exerciseNoteRepository_crudPersistsAcrossObservers(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, PulseDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = RoomExerciseNoteRepository(db.exerciseNoteDao())
            val added = repo.addNote(
                ownerId = "u1",
                exerciseKey = "ex_bicep_curl",
                content = "Focus on slower eccentric movement.",
                sessionId = "sess_1",
                sessionTitleSnapshot = "Dec 2 • Upper Body",
                nowEpochMs = 1_000L,
            )
            assertTrue(added is DomainResult.Success)
            val note = (added as DomainResult.Success).data

            val afterAdd = repo.observeNotes("u1", "ex_bicep_curl").first()
            assertEquals(1, afterAdd.size)
            assertEquals("Focus on slower eccentric movement.", afterAdd.first().content)
            assertEquals("sess_1", afterAdd.first().sessionId)

            val updated = repo.updateNote("u1", note.id, "Increase weight next session.", nowEpochMs = 2_000L)
            assertTrue(updated is DomainResult.Success)
            val afterUpdate = repo.observeNotes("u1", "ex_bicep_curl").first()
            assertEquals("Increase weight next session.", afterUpdate.first().content)

            val deleted = repo.deleteNote("u1", note.id)
            assertTrue(deleted is DomainResult.Success)
            val afterDelete = repo.observeNotes("u1", "ex_bicep_curl").first()
            assertTrue(afterDelete.isEmpty())
        } finally {
            db.close()
        }
    }
}
