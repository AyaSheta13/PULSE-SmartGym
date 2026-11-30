# H8-A Device UI Parity Report

**Phase:** H8-A — Final Physical Device UI Integration, Reactive Verification & Release Handoff  
**Branch:** `feat/hardware-integration`  
**Status:** Software & UI Verified (Physical ESP32 validation deferred to hardware-team handoff)

---

## 1. Device Discovery UI (`DeviceDiscoveryScreen.kt`)

- Removed simulator-only text leaks from `REAL_BLE` paths:
  - `AVAILABLE_DEVICES` displays genuine BLE pairing instructions for `PULSE-IMU-01`.
  - `CONNECTING` uses `"PULSE-IMU-01"` as fallback device name and displays real GATT/MTU/CCCD stage notes.
  - `CONNECTION_FAILED` surfaces the real failure message and reason without `SIM_TIMEOUT_0x18`.
  - `CONNECTED_SUCCESS` displays `"Connection Details (PULSE-IMU-01)"`, `"Connected (BLE GATT)"`, live `IMU Health` (`Validating...`, `Healthy`, `Sensor Fault`), `Sensor Stream` (`Active (100 Hz)`, `Waiting for samples`, `Calibrating`, `Fault`, `Idle / Waiting`), `Gyro Calibration`, and `Curl & Squat` auto-tracking support without `"Simulated Link"` or `"Demonstration Profile"`.
- Preserved `PERMISSION_OR_BLUETOOTH_BLOCKED` recovery actions (`Request Permissions`, `Open Bluetooth Settings`, `Enter Demo Simulation`, `Use Manual Mode`).

## 2. Device Center UI (`MyDeviceScreen.kt` & `DeviceViewModel.kt`)

- Extended `DeviceUiState` in `DeviceViewModel.kt` to expose live `diagnostics: HardwareDiagnosticsSnapshot` and `deviceStatus: ImuDeviceStatus?`.
- Removed stale H2/simulator copy from `MyDeviceScreen.kt`:
  - Removed `"Raw IMU Telemetry Only (Auto-Tracking Disabled in H2)"`.
  - Removed `"Uncalibrated (Calibrate in Diagnostics)"`.
  - Removed `"Start Manual Workout"` in favor of `"Start Workout"` when readiness is pending and `"Start Workout with Auto-Tracking"` when ready.
  - Replaced stale prototype copy in the disconnected card with provider-specific copy (`REAL_BLE` vs `SIMULATED`).
- Added truthful connected `REAL_BLE` status rows:
  - `Connection Status`: `"Connected (BLE GATT)"`
  - `IMU Health`: `"Connected, waiting for sensor data"`, `"IMU healthy"`, or `"Sensor fault"`
  - `Sensor Stream`: `"Streaming (100 Hz)"`, `"Waiting for sensor data"`, `"Calibrating"`, `"Stream fault"`, or `"Idle / Waiting"`
  - `Gyro Calibration`: `"Stationary Gyro Calibrated"` or `"Firmware gyro cal required"`
  - `Tracking Mode`: `"Curl & Squat Auto-Tracking Supported"` or `"Connected • Sensor Readiness Pending"`
- Moved `"IMU Calibration & Placement"` CTA (`button_open_calibration_workflow`) from the disconnected `REAL_BLE` branch into the connected genuine physical branch (`isConnected && !link.isSimulated`).

## 3. Cross-Screen `PulseBluetoothChip` & Readiness Separation

- Audited `PulseNavigationEntryProvider.kt`, `WorkoutSessionViewModel.kt`, `DeviceAssistedRepCounterViewModel.kt`, and `SetExecutionViewModel.kt`:
  - `PulseBluetoothChipStatus` consistently reflects BLE link state (`CONNECTED`, `CONNECTING`, `CONNECTION_LOST`, `FAILED`, `DISCONNECTED`).
  - Sensor/calibration readiness is tracked separately via `SetExecutionPhase` (`Ready`, `InProgress`, `TrackingPaused`, `RecoverableError`) and `HardwareDiagnosticsSnapshot` / `PhysicalReadinessResult`, so a runtime sensor fault while BLE remains `CONNECTED` keeps `PulseBluetoothChipStatus.CONNECTED` while pausing rep tracking.
