package com.ayasheta.pulsesmartgym.core.model.device

enum class DeviceConnectionState {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED,
    CONNECTION_LOST,
    FAILED,
}

enum class ExecutionEnvironmentKind {
    GENUINE,
    DEMO,
}

enum class TrackingMode {
    MANUAL,
    DEVICE_ASSISTED,
}

enum class MeasurementOrigin {
    MANUAL_INPUT,
    SENSOR_TELEMETRY,
    INCOMPLETE_SENSOR_TELEMETRY,
    SIMULATED_TELEMETRY,
    MANUAL_CORRECTION,
}

enum class RepClassification {
    FULL,
    PARTIAL,
    COMPLETED_UNCLASSIFIED,
}

data class RepMeasurement(
    val repIndex: Int,
    val classification: RepClassification,
    val totalDurationMs: Long? = null,
    val concentricDurationMs: Long? = null,
    val eccentricDurationMs: Long? = null,
    val angularRomDegrees: Double? = null,
    val linearRomCm: Double? = null,
    val peakAccelerationMetersPerSecondSquared: Double? = null,
    val origin: MeasurementOrigin = MeasurementOrigin.MANUAL_INPUT,
    val eventId: String? = null,
    val trackingWindowId: String? = null,
    val connectionGeneration: Long? = null,
    val streamEpoch: Long? = null,
    val profileId: String? = null,
    val profileVersion: Int? = null,
    val calibrationRevision: Long? = null,
    val recordedAtEpochMs: Long? = null,
    val metricDefinition: String? = null,
    val algorithmVersion: String? = null,
    val trackingStrategy: String? = null,
    val confidence: Float? = null,
    val qualityNote: String? = null,
)
