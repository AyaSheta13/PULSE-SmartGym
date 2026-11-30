package com.ayasheta.pulsesmartgym.feature

import com.ayasheta.pulsesmartgym.core.model.common.WeightLoad
import com.ayasheta.pulsesmartgym.core.model.device.ExecutionEnvironmentKind
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.device.RepMeasurement
import com.ayasheta.pulsesmartgym.core.model.device.TrackingMode
import com.ayasheta.pulsesmartgym.feature.session.counter.SetDraftSavedStateCodec
import com.ayasheta.pulsesmartgym.feature.session.counter.SetExecutionDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class H7_1SetExecutionLifecycleTest {

    @Test
    fun f06_draftCodecV2_preservesV7ProvenanceAndLegacyV1DoesNotInventProvenance() {
        val rep = RepMeasurement(
            repIndex = 1,
            classification = RepClassification.FULL,
            totalDurationMs = 2400L,
            concentricDurationMs = 1100L,
            eccentricDurationMs = 1300L,
            angularRomDegrees = 108.5,
            linearRomCm = null,
            peakAccelerationMetersPerSecondSquared = 3.25,
            origin = MeasurementOrigin.SENSOR_TELEMETRY,
            eventId = "win1_rep_1",
            trackingWindowId = "win1",
            connectionGeneration = 2L,
            streamEpoch = 3L,
            profileId = "bicep_curl_forearm",
            profileVersion = 2,
            calibrationRevision = 1001L,
            recordedAtEpochMs = 1_700_000_000_000L,
            metricDefinition = "PITCH_DEG_DYNAMIC_ACCEL_RESIDUAL",
        )
        val draft = SetExecutionDraft(
            ownerId = "owner-1",
            environment = ExecutionEnvironmentKind.GENUINE,
            sessionId = "sess-1",
            exerciseId = "se-1",
            setIndex = 1,
            trackingWindowId = "win1",
            fullReps = 1,
            partialReps = 0,
            repRecords = listOf(rep),
            acceptedEventIds = setOf("win1_rep_1"),
            origin = MeasurementOrigin.SENSOR_TELEMETRY,
            actualLoad = WeightLoad.fromKilograms(15.0),
            hasInitializedLoad = true,
            setStartedAtElapsedMs = 1_000L,
            trackingMode = TrackingMode.DEVICE_ASSISTED,
            hadDeviceTracking = true,
            isManualFallback = false,
            revision = 7L,
        )

        val encoded = SetDraftSavedStateCodec.encode(draft)
        val decoded = SetDraftSavedStateCodec.decodeAndValidate(
            raw = encoded,
            expectedOwnerId = "owner-1",
            expectedEnvironment = ExecutionEnvironmentKind.GENUINE,
            expectedSessionId = "sess-1",
            expectedExerciseId = "se-1",
            expectedSetIndex = 1,
            currentElapsedMs = 5_000L,
        )

        assertNotNull(decoded)
        assertEquals(7L, decoded!!.revision)
        assertEquals(1, decoded.repRecords.size)
        val r = decoded.repRecords.first()
        assertEquals("win1_rep_1", r.eventId)
        assertEquals("win1", r.trackingWindowId)
        assertEquals(2L, r.connectionGeneration)
        assertEquals(3L, r.streamEpoch)
        assertEquals("bicep_curl_forearm", r.profileId)
        assertEquals(2, r.profileVersion)
        assertEquals(1001L, r.calibrationRevision)
        assertEquals(1_700_000_000_000L, r.recordedAtEpochMs)
        assertEquals("PITCH_DEG_DYNAMIC_ACCEL_RESIDUAL", r.metricDefinition)

        // Legacy v1 payload decodes cleanly without inventing v7 provenance
        val legacyV1 = "v1|owner-1|GENUINE|sess-1|se-1|1|win1|1|0|SENSOR_TELEMETRY|15000|true|1000|DEVICE_ASSISTED|true|false|1,FULL,2400,1100,1300,108.5,,SENSOR_TELEMETRY,3.25|ev1"
        val decodedV1 = SetDraftSavedStateCodec.decodeAndValidate(
            raw = legacyV1,
            expectedOwnerId = "owner-1",
            expectedEnvironment = ExecutionEnvironmentKind.GENUINE,
            expectedSessionId = "sess-1",
            expectedExerciseId = "se-1",
            expectedSetIndex = 1,
            currentElapsedMs = 5_000L,
        )
        assertNotNull(decodedV1)
        assertEquals(0L, decodedV1!!.revision)
        assertNull(decodedV1.repRecords.first().eventId)
        assertNull(decodedV1.repRecords.first().profileId)
        assertNull(decodedV1.repRecords.first().metricDefinition)
    }
}
