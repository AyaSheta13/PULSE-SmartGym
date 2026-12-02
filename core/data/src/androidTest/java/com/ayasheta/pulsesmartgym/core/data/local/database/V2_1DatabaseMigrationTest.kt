package com.ayasheta.pulsesmartgym.core.data.local.database

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ayasheta.pulsesmartgym.core.data.local.database.entity.RepRecordEntity
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V2_1DatabaseMigrationTest {

    private val testDbName = "pulse_migration_7_8_test.db"

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        PulseDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migration7To8_addsMotionProvenanceColumnsAndPreservesExistingData() = runTest {
        helper.createDatabase(testDbName, 7).apply {
            execSQL(
                """
                INSERT INTO workout_sessions (id, ownerProfileId, sourcePlanId, planNameSnapshot, startedAtEpochMs, endedAtEpochMs, status)
                VALUES ('sess-7', 'owner-1', NULL, 'Upper', 1000, 2000, 'COMPLETED')
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO session_exercises (id, sessionId, sourceExerciseId, exerciseNameSnapshot, muscleGroupSnapshot, equipmentSnapshot, trackingCategorySnapshot, orderIndex)
                VALUES ('se-7', 'sess-7', NULL, 'Dumbbell Bicep Curl', 'BICEPS', 'DUMBBELL', 'ANGULAR', 0)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO performed_sets (id, sessionId, sessionExerciseId, setIndex, fullReps, partialReps, actualLoadGrams, completedAtEpochMs, trackingMode, origin, durationMs)
                VALUES ('set-7', 'sess-7', 'se-7', 1, 8, 1, 12500, 2000, 'DEVICE_ASSISTED', 'SENSOR_TELEMETRY', 24000)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO rep_records (id, performedSetId, repIndex, classification, totalDurationMs, concentricDurationMs, eccentricDurationMs, angularRomDegrees, linearRomCm, peakAccelerationMetersPerSecondSquared, origin)
                VALUES ('rep-7', 'set-7', 1, 'FULL', 2300, 1100, 1200, 108.5, NULL, 3.4, 'SENSOR_TELEMETRY')
                """.trimIndent(),
            )
            close()
        }

        helper.runMigrationsAndValidate(testDbName, 8, true, PulseDatabase.MIGRATION_7_8).close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(context, PulseDatabase::class.java, testDbName)
            .addMigrations(PulseDatabase.MIGRATION_7_8, PulseDatabase.MIGRATION_8_9)
            .allowMainThreadQueries()
            .build()

        try {
            val existingReps = db.workoutSessionDao().getRepRecordsForSet("set-7")
            assertEquals(1, existingReps.size)
            val legacyRep = existingReps.first()
            assertEquals("rep-7", legacyRep.id)
            assertEquals(108.5, legacyRep.angularRomDegrees ?: 0.0, 1e-4)
            assertNull(legacyRep.algorithmVersion)
            assertNull(legacyRep.trackingStrategy)
            assertNull(legacyRep.confidence)
            assertNull(legacyRep.qualityNote)

            db.workoutSessionDao().insertRepRecords(
                listOf(
                    RepRecordEntity(
                        id = "rep-8",
                        performedSetId = "set-7",
                        repIndex = 2,
                        classification = RepClassification.COMPLETED_UNCLASSIFIED,
                        totalDurationMs = 2100L,
                        concentricDurationMs = 1000L,
                        eccentricDurationMs = 1100L,
                        angularRomDegrees = null,
                        linearRomCm = null,
                        peakAccelerationMetersPerSecondSquared = 2.8,
                        origin = MeasurementOrigin.SENSOR_TELEMETRY,
                        algorithmVersion = "2.1.0",
                        trackingStrategy = "LINEAR_CYCLE",
                        confidence = 0.86f,
                        qualityNote = "linear cycle completed",
                    ),
                ),
            )
            val updatedReps = db.workoutSessionDao().getRepRecordsForSet("set-7")
            assertEquals(2, updatedReps.size)
            val newRep = updatedReps.first { it.id == "rep-8" }
            assertEquals(RepClassification.COMPLETED_UNCLASSIFIED, newRep.classification)
            assertNull(newRep.angularRomDegrees)
            assertNull(newRep.linearRomCm)
            assertEquals("2.1.0", newRep.algorithmVersion)
            assertEquals("LINEAR_CYCLE", newRep.trackingStrategy)
            assertEquals(0.86f, newRep.confidence ?: 0f, 1e-4f)
            assertEquals("linear cycle completed", newRep.qualityNote)
            assertNotNull(db.calibrationDao())
        } finally {
            db.close()
            context.deleteDatabase(testDbName)
        }
    }
}
