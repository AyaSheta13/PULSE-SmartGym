package com.ayasheta.pulsesmartgym.core.data.device.ble

import com.ayasheta.pulsesmartgym.core.model.device.HardwareDataOrigin
import com.ayasheta.pulsesmartgym.core.model.device.ImuDeviceStatus
import com.ayasheta.pulsesmartgym.core.model.device.ImuPacketMetadata
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuSampleQuality
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class DecodedImuRawSample(
    val batchSampleIndex: Int,
    val dtUs: Long,
    val rawDeviceTimestampUs: Long,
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
)

sealed interface DecodedPulseImuPacket {
    data class ImuData(
        val protocolVersion: Int,
        val flags: Int,
        val isBatch: Boolean,
        val gyroCalApplied: Boolean,
        val imuError: Boolean,
        val saturated: Boolean,
        val calibrating: Boolean,
        val sampleCount: Int,
        val sequenceNumber: Int,
        val t0Us: Long,
        val payloadBytes: Int,
        val samples: List<DecodedImuRawSample>,
        val rawHex: String,
    ) : DecodedPulseImuPacket {
        fun toMetadata(
            connectionGeneration: Long,
            streamEpoch: Long,
            receivedAtEpochMs: Long,
        ): ImuPacketMetadata = ImuPacketMetadata(
            protocolVersion = protocolVersion,
            flags = flags,
            isBatch = isBatch,
            sampleCount = sampleCount,
            sequenceNumber = sequenceNumber,
            t0Us = t0Us,
            payloadBytes = payloadBytes,
            connectionGeneration = connectionGeneration,
            streamEpoch = streamEpoch,
            receivedAtEpochMs = receivedAtEpochMs,
        )

        fun toDomainSamples(
            connectionGeneration: Long,
            streamEpoch: Long,
            unwrappedTimestampsUs: List<Long>,
            rawMode: Boolean,
            conservativeTransition: Boolean,
            origin: HardwareDataOrigin,
            discontinuityBefore: Boolean = false,
        ): List<ImuSample> {
            val quality = ImuSampleQuality(
                imuError = imuError,
                saturated = saturated,
                calibrating = calibrating,
                gyroCalApplied = gyroCalApplied,
                rawMode = rawMode,
                conservativeTransition = conservativeTransition,
            )
            return samples.mapIndexed { idx, s ->
                ImuSample(
                    deviceTimestampUs = s.rawDeviceTimestampUs,
                    unwrappedTimestampUs = unwrappedTimestampsUs[idx],
                    sequenceNumber = sequenceNumber,
                    batchSampleIndex = s.batchSampleIndex,
                    connectionGeneration = connectionGeneration,
                    streamEpoch = streamEpoch,
                    rawAx = s.rawAx,
                    rawAy = s.rawAy,
                    rawAz = s.rawAz,
                    rawGx = s.rawGx,
                    rawGy = s.rawGy,
                    rawGz = s.rawGz,
                    accelXMps2 = s.accelXMps2,
                    accelYMps2 = s.accelYMps2,
                    accelZMps2 = s.accelZMps2,
                    gyroXDps = s.gyroXDps,
                    gyroYDps = s.gyroYDps,
                    gyroZDps = s.gyroZDps,
                    quality = quality,
                    origin = origin,
                    discontinuityBefore = discontinuityBefore && idx == 0,
                )
            }
        }
    }

    data class ControlStatus(
        val status: ImuDeviceStatus,
        val rawHex: String,
    ) : DecodedPulseImuPacket

    data class UnsupportedCharacteristic(
        val characteristicUuid: String,
        val rawHex: String,
    ) : DecodedPulseImuPacket

    data class Malformed(
        val reason: String,
        val characteristicUuid: String,
        val rawHex: String,
    ) : DecodedPulseImuPacket
}

/**
 * Pure-Kotlin decoder for the actual `PULSE-IMU-01` v1 BLE protocol (`pulse_esp32_ble.ino`).
 *
 * Dispatches strictly by characteristic UUID (never by payload length alone, as both single-sample
 * IMU packets and Control & Status packets are 20 bytes). Uses little-endian framing with no
 * application-level CRC-8.
 */
class PulseImuPacketDecoder(
    private val expectedProtocolVersion: Int = 1,
    private val imuDataCharacteristicUuid: String = BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
    private val controlStatusCharacteristicUuid: String = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
) {
    fun decode(characteristicUuid: String, payload: ByteArray): DecodedPulseImuPacket {
        val hex = payload.toHexString()
        return when {
            characteristicUuid.equals(imuDataCharacteristicUuid, ignoreCase = true) ->
                decodeImuData(characteristicUuid, payload, hex)
            characteristicUuid.equals(controlStatusCharacteristicUuid, ignoreCase = true) ->
                decodeControlStatus(characteristicUuid, payload, hex)
            else -> DecodedPulseImuPacket.UnsupportedCharacteristic(characteristicUuid, hex)
        }
    }

    fun decodeImuData(
        characteristicUuid: String = imuDataCharacteristicUuid,
        payload: ByteArray,
        hex: String = payload.toHexString(),
    ): DecodedPulseImuPacket {
        if (payload.size < HEADER_SIZE_BYTES) {
            return DecodedPulseImuPacket.Malformed(
                reason = "IMU packet too short (${payload.size} bytes, minimum $HEADER_SIZE_BYTES)",
                characteristicUuid = characteristicUuid,
                rawHex = hex,
            )
        }
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val flags = buf.get().toInt() and 0xFF
        val version = flags and FLAG_VERSION_MASK
        if (version != expectedProtocolVersion) {
            return DecodedPulseImuPacket.Malformed(
                reason = "Unsupported protocol version $version (expected $expectedProtocolVersion)",
                characteristicUuid = characteristicUuid,
                rawHex = hex,
            )
        }
        val sampleCount = buf.get().toInt() and 0xFF
        val sequenceNumber = buf.short.toInt() and 0xFFFF
        val t0Us = buf.int.toLong() and 0xFFFF_FFFFL

        val isBatch = (flags and DATA_FLAG_IS_BATCH) != 0
        if (sampleCount !in 1..MAX_BATCH_SAMPLES) {
            return DecodedPulseImuPacket.Malformed(
                reason = "Invalid sample count $sampleCount (must be 1..$MAX_BATCH_SAMPLES)",
                characteristicUuid = characteristicUuid,
                rawHex = hex,
            )
        }
        if (!isBatch && sampleCount != 1) {
            return DecodedPulseImuPacket.Malformed(
                reason = "Invalid single/batch flag combination: IS_BATCH=0 with sample_count=$sampleCount",
                characteristicUuid = characteristicUuid,
                rawHex = hex,
            )
        }
        if (isBatch && sampleCount < 2) {
            return DecodedPulseImuPacket.Malformed(
                reason = "Invalid single/batch flag combination: IS_BATCH=1 with sample_count=$sampleCount",
                characteristicUuid = characteristicUuid,
                rawHex = hex,
            )
        }

        val expectedSize = if (!isBatch) {
            SINGLE_PACKET_SIZE_BYTES
        } else {
            HEADER_SIZE_BYTES + sampleCount * BATCH_SAMPLE_SIZE_BYTES
        }
        if (payload.size != expectedSize) {
            return DecodedPulseImuPacket.Malformed(
                reason = "Invalid IMU packet length ${payload.size} bytes (expected $expectedSize for sample_count=$sampleCount, isBatch=$isBatch)",
                characteristicUuid = characteristicUuid,
                rawHex = hex,
            )
        }

        val samples = ArrayList<DecodedImuRawSample>(sampleCount)
        var prevDtUs = -1L
        for (i in 0 until sampleCount) {
            val dtUs = if (isBatch) {
                (buf.short.toInt() and 0xFFFF).toLong()
            } else {
                0L
            }
            if (isBatch && i == 0 && dtUs != 0L) {
                return DecodedPulseImuPacket.Malformed(
                    reason = "Invalid first batch timestamp offset dt_us=$dtUs (expected 0)",
                    characteristicUuid = characteristicUuid,
                    rawHex = hex,
                )
            }
            if (isBatch && i > 0 && dtUs <= prevDtUs) {
                return DecodedPulseImuPacket.Malformed(
                    reason = "Non-monotonic batch timestamp offset dt_us=$dtUs <= previous=$prevDtUs at sample $i",
                    characteristicUuid = characteristicUuid,
                    rawHex = hex,
                )
            }
            prevDtUs = dtUs
            val rawAx = buf.short
            val rawAy = buf.short
            val rawAz = buf.short
            val rawGx = buf.short
            val rawGy = buf.short
            val rawGz = buf.short

            val rawTimestampUs = (t0Us + dtUs) and 0xFFFF_FFFFL
            samples.add(
                DecodedImuRawSample(
                    batchSampleIndex = i,
                    dtUs = dtUs,
                    rawDeviceTimestampUs = rawTimestampUs,
                    rawAx = rawAx,
                    rawAy = rawAy,
                    rawAz = rawAz,
                    rawGx = rawGx,
                    rawGy = rawGy,
                    rawGz = rawGz,
                    accelXMps2 = rawAx * ACCEL_SCALE_MPS2_PER_LSB,
                    accelYMps2 = rawAy * ACCEL_SCALE_MPS2_PER_LSB,
                    accelZMps2 = rawAz * ACCEL_SCALE_MPS2_PER_LSB,
                    gyroXDps = rawGx / GYRO_LSB_PER_DPS,
                    gyroYDps = rawGy / GYRO_LSB_PER_DPS,
                    gyroZDps = rawGz / GYRO_LSB_PER_DPS,
                ),
            )
        }

        return DecodedPulseImuPacket.ImuData(
            protocolVersion = version,
            flags = flags,
            isBatch = isBatch,
            gyroCalApplied = (flags and DATA_FLAG_GYRO_CAL_APPLIED) != 0,
            imuError = (flags and DATA_FLAG_IMU_ERROR) != 0,
            saturated = (flags and DATA_FLAG_SATURATED) != 0,
            calibrating = (flags and DATA_FLAG_CALIBRATING) != 0,
            sampleCount = sampleCount,
            sequenceNumber = sequenceNumber,
            t0Us = t0Us,
            payloadBytes = payload.size,
            samples = samples,
            rawHex = hex,
        )
    }

    fun decodeControlStatus(
        characteristicUuid: String = controlStatusCharacteristicUuid,
        payload: ByteArray,
        hex: String = payload.toHexString(),
    ): DecodedPulseImuPacket {
        if (payload.size != STATUS_PACKET_SIZE_BYTES) {
            return DecodedPulseImuPacket.Malformed(
                reason = "Invalid Control & Status packet length ${payload.size} bytes (expected $STATUS_PACKET_SIZE_BYTES)",
                characteristicUuid = characteristicUuid,
                rawHex = hex,
            )
        }
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val statusFlags = buf.get().toInt() and 0xFF
        val whoAmI = buf.get().toInt() and 0xFF
        val i2cErrorCount = buf.short.toInt() and 0xFFFF
        val droppedPacketsFirmware = buf.short.toInt() and 0xFFFF
        val biasXCdps = buf.short.toInt()
        val biasYCdps = buf.short.toInt()
        val biasZCdps = buf.short.toInt()
        val actualRateChz = buf.short.toInt() and 0xFFFF
        val negotiatedMtu = buf.short.toInt() and 0xFFFF
        val uptimeMs = buf.int.toLong() and 0xFFFF_FFFFL

        val status = ImuDeviceStatus(
            rawFlags = statusFlags,
            imuOk = (statusFlags and STAT_FLAG_IMU_OK) != 0,
            gyroCal = (statusFlags and STAT_FLAG_GYRO_CAL) != 0,
            calibrating = (statusFlags and STAT_FLAG_CALIBRATING) != 0,
            calMotionErr = (statusFlags and STAT_FLAG_CAL_MOTION_ERR) != 0,
            streaming = (statusFlags and STAT_FLAG_STREAMING) != 0,
            rawMode = (statusFlags and STAT_FLAG_RAW_MODE) != 0,
            nonStdWhoAmI = (statusFlags and STAT_FLAG_NON_STD_WHOAMI) != 0,
            satSeen = (statusFlags and STAT_FLAG_SAT_SEEN) != 0,
            whoAmI = whoAmI,
            i2cErrorCount = i2cErrorCount,
            droppedPacketsFirmware = droppedPacketsFirmware,
            gyroBiasXDps = biasXCdps / 100.0,
            gyroBiasYDps = biasYCdps / 100.0,
            gyroBiasZDps = biasZCdps / 100.0,
            actualRateHz = actualRateChz / 100.0,
            negotiatedMtu = negotiatedMtu,
            uptimeMs = uptimeMs,
            rawHex = hex,
        )
        return DecodedPulseImuPacket.ControlStatus(status = status, rawHex = hex)
    }

    companion object {
        const val HEADER_SIZE_BYTES = 8
        const val SINGLE_PACKET_SIZE_BYTES = 20
        const val BATCH_SAMPLE_SIZE_BYTES = 14
        const val STATUS_PACKET_SIZE_BYTES = 20
        const val MAX_BATCH_SAMPLES = 5

        const val FLAG_VERSION_MASK = 0x07
        const val DATA_FLAG_GYRO_CAL_APPLIED = 0x08
        const val DATA_FLAG_IMU_ERROR = 0x10
        const val DATA_FLAG_SATURATED = 0x20
        const val DATA_FLAG_CALIBRATING = 0x40
        const val DATA_FLAG_IS_BATCH = 0x80

        const val STAT_FLAG_IMU_OK = 0x01
        const val STAT_FLAG_GYRO_CAL = 0x02
        const val STAT_FLAG_CALIBRATING = 0x04
        const val STAT_FLAG_CAL_MOTION_ERR = 0x08
        const val STAT_FLAG_STREAMING = 0x10
        const val STAT_FLAG_RAW_MODE = 0x20
        const val STAT_FLAG_NON_STD_WHOAMI = 0x40
        const val STAT_FLAG_SAT_SEEN = 0x80

        const val GRAVITY_MPS2 = 9.80665
        const val ACCEL_LSB_PER_G = 16384.0
        const val ACCEL_SCALE_MPS2_PER_LSB = GRAVITY_MPS2 / ACCEL_LSB_PER_G
        const val GYRO_LSB_PER_DPS = 131.0

        private fun ByteArray.toHexString(): String =
            joinToString(" ") { b -> "%02X".format(b.toInt() and 0xFF) }
    }
}
