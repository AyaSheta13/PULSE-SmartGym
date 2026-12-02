package com.ayasheta.pulsesmartgym.core.data.local.database

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class H7DatabaseMigrationTest {

    private val testDbName = "pulse_migration_6_7_test.db"

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        PulseDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migration6To7_addsProvenanceColumnsAndPreservesExistingData() = runTest {
        helper.createDatabase(testDbName, 6).apply {
            execSQL(
                """
                INSERT INTO workout_sessions (id, ownerProfileId, sourcePlanId, planNameSnapshot, startedAtEpochMs, endedAtEpochMs, status)
                VALUES ('sess-1', 'owner-1', NULL, 'Upper', 1000, 2000, 'COMPLETED')
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO session_exercises (id, sessionId, sourceExerciseId, exerciseNameSnapshot, muscleGroupSnapshot, equipmentSnapshot, trackingCategorySnapshot, orderIndex)
                VALUES ('se-1', 'sess-1', NULL, 'Dumbbell Bicep Curl', 'BICEPS', 'DUMBBELL', 'ANGULAR', 0)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO performed_sets (id, sessionId, sessionExerciseId, setIndex, fullReps, partialReps, actualLoadGrams, completedAtEpochMs, trackingMode, origin, durationMs)
                VALUES ('set-1', 'sess-1', 'se-1', 1, 8, 1, 12500, 2000, 'DEVICE_ASSISTED', 'SENSOR_TELEMETRY', 24000)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO rep_records (id, performedSetId, repIndex, classification, totalDurationMs, concentricDurationMs, eccentricDurationMs, angularRomDegrees, linearRomCm, peakAccelerationMetersPerSecondSquared, origin)
                VALUES ('rep-1', 'set-1', 1, 'FULL', 2300, 1100, 1200, 108.5, NULL, 3.4, 'SENSOR_TELEMETRY')
                """.trimIndent(),
            )
            close()
        }

        helper.runMigrationsAndValidate(testDbName, 7, true, PulseDatabase.MIGRATION_6_7).close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(context, PulseDatabase::class.java, testDbName)
            .addMigrations(PulseDatabase.MIGRATION_6_7, PulseDatabase.MIGRATION_7_8, PulseDatabase.MIGRATION_8_9)
            .allowMainThreadQueries()
            .build()

        try {
            val set = db.workoutSessionDao().findPerformedSet("sess-1", "se-1", 1)
            assertNotNull(set)
            assertEquals("set-1", set!!.id)
            assertEquals(8, set.fullReps)
            assertNull(set.trackingWindowId)
            assertNull(set.profileId)
            assertNull(set.profileVersion)
            assertNull(set.calibrationRevision)

            val reps = db.workoutSessionDao().getRepRecordsForSet("set-1")
            assertEquals(1, reps.size)
            val rep = reps.first()
            assertEquals("rep-1", rep.id)
            assertEquals(108.5, rep.angularRomDegrees ?: 0.0, 1e-4)
            assertNull(rep.eventId)
            assertNull(rep.trackingWindowId)
            assertNull(rep.connectionGeneration)
            assertNull(rep.streamEpoch)
            assertNull(rep.profileId)
            assertNull(rep.profileVersion)
            assertNull(rep.calibrationRevision)
            assertNull(rep.recordedAtEpochMs)
            assertNull(rep.metricDefinition)
            assertNotNull(db.calibrationDao())
        } finally {
            db.close()
            context.deleteDatabase(testDbName)
        }
    }
}
