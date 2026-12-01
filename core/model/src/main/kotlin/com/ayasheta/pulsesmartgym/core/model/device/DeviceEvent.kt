package com.ayasheta.pulsesmartgym.core.model.device

data class DeviceRepEvent(
    val eventId: String,
    val providerType: DeviceProviderType,
    val connectionGeneration: Long,
    val trackingWindowId: String,
    val sequenceNumber: Long? = null,
    val classification: RepClassification,
    val totalDurationMs: Long? = null,
    val concentricDurationMs: Long? = null,
    val eccentricDurationMs: Long? = null,
    val angularRomDegrees: Double? = null,
    val linearRomCm: Double? = null,
    val peakAccelerationMetersPerSecondSquared: Double? = null,
    val origin: MeasurementOrigin,
    val streamEpoch: Long = 0L,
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

sealed interface DeviceEvent {
    data class RepRecorded(val rep: DeviceRepEvent) : DeviceEvent
    data class BatteryUpdated(
        val connectionGeneration: Long,
        val percent: Int,
    ) : DeviceEvent
}
