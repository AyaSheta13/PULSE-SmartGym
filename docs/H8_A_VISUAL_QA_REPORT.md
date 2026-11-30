# H8-A Visual QA Report

**Phase:** H8-A — Final Physical Device UI Integration, Reactive Verification & Release Handoff  
**Branch:** `feat/hardware-integration`  
**Emulator:** `Medium_Phone_API_36.0` (API 36)

---

## 1. Captured Screenshots (`docs/screenshots/h8a/`)

| Screenshot | Screen & State | Visual QA Verification |
|---|---|---|
| `h8a_my_device_disconnected_ble.png` | `MyDeviceScreenContent` (`REAL_BLE`, Disconnected) | Clean provider toggle, Search CTA, no simulator leaks, no calibration CTA when disconnected |
| `h8a_my_device_connected_healthy.png` | `MyDeviceScreenContent` (`REAL_BLE`, Connected Healthy) | `"Connected (BLE GATT)"`, `"IMU healthy"`, `"Streaming (100 Hz)"`, `"Stationary Gyro Calibrated"`, `"Curl & Squat Auto-Tracking Supported"`, `"IMU Calibration & Placement"` CTA |
| `h8a_discovery_connected_ble.png` | `DeviceDiscoveryScreenContent` (`CONNECTED_SUCCESS`, `REAL_BLE`) | `"Connection Details (PULSE-IMU-01)"`, `"Connected (BLE GATT)"`, `"Healthy"`, `"Calibration Required"` |
| `h8a_discovery_failed_ble.png` | `DeviceDiscoveryScreenContent` (`CONNECTION_FAILED`, `REAL_BLE`) | Real GATT timeout error without `SIM_TIMEOUT_0x18` |
| `h8a_squat_ready.png` | `SetExecutionScreen` (Squat `Ready`, Calibrated) | `Connected` chip, `Start Set` CTA, calibrated Squat target |
| `h8a_squat_waiting_imu.png` | `SetExecutionScreen` (Squat `InProgress`, Waiting) | `"Waiting for IMU"` live chart state |
| `h8a_squat_rep1_live.png` | `SetExecutionScreen` (Squat `Rep #1 • Live`) | `AUTO REPS 1 / 5`, `"Rep #1 • Live"`, live Thigh Pitch (°) curve |
| `h8a_squat_rep2_live.png` | `SetExecutionScreen` (Squat `Rep #2 • Live`) | `AUTO REPS 2 / 5` (1 full + 1 partial), `"Rep #2 • Live"` |
| `h8a_tracking_paused_ble_connected.png` | `SetExecutionScreen` (`TrackingPaused`, BLE `CONNECTED`) | Green `Connected` chip preserved; `"Tracking Paused"` badge; `Retry Tracking` & `Continue Manually` recovery card |
