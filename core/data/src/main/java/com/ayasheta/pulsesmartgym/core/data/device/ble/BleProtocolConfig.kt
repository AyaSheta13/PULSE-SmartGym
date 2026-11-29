package com.ayasheta.pulsesmartgym.core.data.device.ble

enum class BleProtocolFamily {
    PULSE_IMU_V1,
    LEGACY_REP_SUMMARY,
}

/**
 * Configurable BLE protocol parameters for physical hardware integration.
 *
 * Production builds use [pulseImuV1Config] for the audited `PULSE-IMU-01` firmware
 * (`pulse_esp32_ble.ino`). Physical over-the-air validation remains tracked separately from
 * firmware-source protocol compatibility.
 */
data class BleProtocolConfig(
    val isProtocolConfirmed: Boolean = false,
    val isSensorCalibrated: Boolean = false,
    val protocolFamily: BleProtocolFamily = BleProtocolFamily.PULSE_IMU_V1,
    val protocolVersion: Int = 1,
    val serviceUuid: String? = null,
    val telemetryCharacteristicUuid: String? = null,
    val commandCharacteristicUuid: String? = null,
    val batteryCharacteristicUuid: String? = null,
    val deviceNamePrefixes: List<String> = listOf("PULSE-IMU-01", "PULSE"),
    val targetSampleRateHz: Int = 100,
    val requestedMtu: Int = 247,
    val scanTimeoutMs: Long = 12_000L,
    val connectTimeoutMs: Long = 10_000L,
    val gattOperationTimeoutMs: Long = 5_000L,
) {
    fun hasValidUuids(): Boolean =
        !serviceUuid.isNullOrBlank() && !telemetryCharacteristicUuid.isNullOrBlank()

    companion object {
        const val PULSE_IMU_DEVICE_NAME = "PULSE-IMU-01"
        const val PULSE_IMU_SERVICE_UUID = "9a500001-b5a3-f393-e0a9-e50e24dcca9e"
        const val PULSE_IMU_DATA_CHAR_UUID = "9a500002-b5a3-f393-e0a9-e50e24dcca9e"
        const val PULSE_IMU_CONTROL_STATUS_CHAR_UUID = "9a500003-b5a3-f393-e0a9-e50e24dcca9e"

        /**
         * Authoritative `PULSE-IMU-01` v1 BLE configuration derived from `pulse_esp32_ble.ino`.
         */
        fun pulseImuV1Config(): BleProtocolConfig = BleProtocolConfig(
            isProtocolConfirmed = true,
            isSensorCalibrated = false,
            protocolFamily = BleProtocolFamily.PULSE_IMU_V1,
            protocolVersion = 1,
            serviceUuid = PULSE_IMU_SERVICE_UUID,
            telemetryCharacteristicUuid = PULSE_IMU_DATA_CHAR_UUID,
            commandCharacteristicUuid = PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            batteryCharacteristicUuid = null,
            deviceNamePrefixes = listOf(PULSE_IMU_DEVICE_NAME, "PULSE"),
            targetSampleRateHz = 100,
            requestedMtu = 247,
        )

        /**
         * Legacy pre-hardware Nordic-UART rep-summary test config. Isolated for pre-H1 regression tests only.
         */
        fun proposedTestConfig(isSensorCalibrated: Boolean = false): BleProtocolConfig = BleProtocolConfig(
            isProtocolConfirmed = true,
            isSensorCalibrated = isSensorCalibrated,
            protocolFamily = BleProtocolFamily.LEGACY_REP_SUMMARY,
            protocolVersion = 1,
            serviceUuid = "6e400001-b5a3-f393-e0a9-e50e24dcca9e",
            telemetryCharacteristicUuid = "6e400003-b5a3-f393-e0a9-e50e24dcca9e",
            commandCharacteristicUuid = "6e400002-b5a3-f393-e0a9-e50e24dcca9e",
            batteryCharacteristicUuid = "00002a19-0000-1000-8000-00805f9b34fb",
            requestedMtu = 64,
        )
    }
}
