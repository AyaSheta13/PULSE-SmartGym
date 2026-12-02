package com.ayasheta.pulsesmartgym.core.data.local.database

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ayasheta.pulsesmartgym.core.data.repository.calibration.RoomCalibrationRepository
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class H4CalibrationPersistenceAndMigrationTest {

    private val testDbName = "pulse_migration_5_6_test.db"

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        PulseDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migration5To6_createsScopedCalibrationsAndPreservesExistingData() = runTest {
        helper.createDatabase(testDbName, 5).apply {
            execSQL(
                """
                INSERT INTO exercises (id, name, muscleGroup, equipment, trackingCategory, description, imageKey, isHardwareTrackingSupported)
                VALUES ('ex_bicep_curl', 'Dumbbell Bicep Curl', 'BICEPS', 'DUMBBELL', 'ANGULAR', 'Curl', 'bicep_curl', 0)
                """.trimIndent(),
            )
            close()
        }

        helper.runMigrationsAndValidate(testDbName, 6, true, PulseDatabase.MIGRATION_5_6).close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(context, PulseDatabase::class.java, testDbName)
            .addMigrations(PulseDatabase.MIGRATION_5_6, PulseDatabase.MIGRATION_6_7, PulseDatabase.MIGRATION_7_8, PulseDatabase.MIGRATION_8_9)
            .allowMainThreadQueries()
            .build()

        try {
            assertNotNull(db.exerciseDao().getById("ex_bicep_curl"))

            val repo = RoomCalibrationRepository(db.calibrationDao())
            val record = ScopedCalibrationRecord(
                ownerId = "owner-1",
                deviceId = "AA:BB:CC:DD:EE:01",
                firmwareSignature = "whoAmI=104",
                exerciseId = "ex_bicep_curl",
                profileId = "bicep_curl_forearm",
                profileVersion = 2,
                placement = SensorPlacement.FOREARM,
                mountingOrientation = MountingOrientation.IDENTITY,
                gyroBiasXDps = 1.2f,
                gyroBiasYDps = -0.8f,
                gyroBiasZDps = 0.5f,
                referenceRollDeg = 2.0f,
                referencePitchDeg = -84.0f,
                confidence = 0.94f,
                calibrationRevision = 1L,
                calibratedAtEpochMs = 1_700_000_000_000L,
            )
            repo.saveValidCalibration(record)

            // Same scope returns record
            val loaded = repo.getCalibration("owner-1", "AA:BB:CC:DD:EE:01", "ex_bicep_curl")
            assertNotNull(loaded)
            assertEquals(0.94f, loaded!!.confidence, 1e-4f)

            // Different device or owner returns null
            assertNull(repo.getCalibration("owner-1", "AA:BB:CC:DD:EE:02", "ex_bicep_curl"))
            assertNull(repo.getCalibration("owner-2", "AA:BB:CC:DD:EE:01", "ex_bicep_curl"))

            // Compatible check keeps record
            assertFalse(
                repo.invalidateIfIncompatible(
                    ownerId = "owner-1",
                    deviceId = "AA:BB:CC:DD:EE:01",
                    exerciseId = "ex_bicep_curl",
                    firmwareSignature = "whoAmI=104",
                    profileId = "bicep_curl_forearm",
                    profileVersion = 2,
                    placement = SensorPlacement.FOREARM,
                    mountingOrientation = MountingOrientation.IDENTITY,
                ),
            )
            assertNotNull(repo.getCalibration("owner-1", "AA:BB:CC:DD:EE:01", "ex_bicep_curl"))

            // Orientation change invalidates record
            assertTrue(
                repo.invalidateIfIncompatible(
                    ownerId = "owner-1",
                    deviceId = "AA:BB:CC:DD:EE:01",
                    exerciseId = "ex_bicep_curl",
                    firmwareSignature = "whoAmI=104",
                    profileId = "bicep_curl_forearm",
                    profileVersion = 2,
                    placement = SensorPlacement.FOREARM,
                    mountingOrientation = MountingOrientation.FLIPPED_180_Z,
                ),
            )
            assertNull(repo.getCalibration("owner-1", "AA:BB:CC:DD:EE:01", "ex_bicep_curl"))
        } finally {
            db.close()
            context.deleteDatabase(testDbName)
        }
    }
}
