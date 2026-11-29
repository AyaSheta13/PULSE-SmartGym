package com.ayasheta.pulsesmartgym.core.model.device

/**
 * Binary opcodes supported by the PULSE-IMU-01 Control & Status characteristic (9a500003-...).
 */
enum class PulseImuCommand(val opcode: Byte, val label: String) {
    CAL(0x01.toByte(), "CAL"),
    RST(0x02.toByte(), "RST"),
    RAW1(0x03.toByte(), "RAW1"),
    RAW0(0x04.toByte(), "RAW0"),
    START(0x05.toByte(), "START"),
    STOP(0x06.toByte(), "STOP"),
}

enum class CommandExecutionState {
    IDLE,
    QUEUED,
    GATT_WRITE_COMPLETED,
    CONFIRMED,
    FAILED,
    TIMED_OUT,
}

data class CommandStatusSnapshot(
    val command: PulseImuCommand? = null,
    val state: CommandExecutionState = CommandExecutionState.IDLE,
    val detail: String? = null,
    val timestampMs: Long? = null,
)

enum class CalibrationPhase {
    UNKNOWN,
    UNCALIBRATED,
    CALIBRATING,
    CALIBRATED,
    MOTION_REJECTED,
    TIMED_OUT,
    FAILED,
}

enum class ImuStreamState {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    SUBSCRIBED,
    INITIAL_STATUS_PENDING,
    STREAMING,
    STALLED,
    PAUSED,
    CALIBRATING,
    FAULT,
}

data class ImuDiscontinuityEvent(
    val connectionGeneration: Long,
    val streamEpoch: Long,
    val reason: String,
    val missingPackets: Long = 0L,
)

sealed interface ImuMeasurementInput {
    val connectionGeneration: Long
    val streamEpoch: Long

    data class Sample(val sample: ImuSample) : ImuMeasurementInput {
        override val connectionGeneration: Long get() = sample.connectionGeneration
        override val streamEpoch: Long get() = sample.streamEpoch
    }

    data class Discontinuity(val event: ImuDiscontinuityEvent) : ImuMeasurementInput {
        override val connectionGeneration: Long get() = event.connectionGeneration
        override val streamEpoch: Long get() = event.streamEpoch
    }
}

data class ImuSampleQuality(
    val imuError: Boolean,
    val saturated: Boolean,
    val calibrating: Boolean,
    val gyroCalApplied: Boolean,
    val rawMode: Boolean,
    val conservativeTransition: Boolean = false,
)

data class ImuPacketMetadata(
    val protocolVersion: Int,
    val flags: Int,
    val isBatch: Boolean,
    val sampleCount: Int,
    val sequenceNumber: Int,
    val t0Us: Long,
    val payloadBytes: Int,
    val connectionGeneration: Long,
    val streamEpoch: Long,
    val receivedAtEpochMs: Long,
)

data class ImuSample(
    val deviceTimestampUs: Long,
    val unwrappedTimestampUs: Long,
    val sequenceNumber: Int,
    val batchSampleIndex: Int,
    val connectionGeneration: Long,
    val streamEpoch: Long,
    val rawAx: Short,
    val rawAy: Short,
    val rawAz: Short,
    val rawGx: Short,
    val rawGy: Short,
    val rawGz: Short,
    val accelXMps2: Double,
    val accelYMps2: Double,
    val accelZMps2: Double,
    val gyroXDps: Double,
    val gyroYDps: Double,
    val gyroZDps: Double,
    val quality: ImuSampleQuality,
    val origin: HardwareDataOrigin,
    val discontinuityBefore: Boolean = false,
)

/**
 * Decoded 20-byte Control & Status packet from characteristic 9a500003-b5a3-f393-e0a9-e50e24dcca9e.
 */
data class ImuDeviceStatus(
    val rawFlags: Int,
    val imuOk: Boolean,
    val gyroCal: Boolean,
    val calibrating: Boolean,
    val calMotionErr: Boolean,
    val streaming: Boolean,
    val rawMode: Boolean,
    val nonStdWhoAmI: Boolean,
    val satSeen: Boolean,
    val whoAmI: Int,
    val i2cErrorCount: Int,
    val droppedPacketsFirmware: Int,
    val gyroBiasXDps: Double,
    val gyroBiasYDps: Double,
    val gyroBiasZDps: Double,
    val actualRateHz: Double,
    val negotiatedMtu: Int,
    val uptimeMs: Long,
    val rawHex: String = "",
)
