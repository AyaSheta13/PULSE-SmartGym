# H7 End-to-End Verification Report (Curl + Squat)

**Project:** PULSE Smart Gym  
**Branch:** `feat/hardware-integration`  
**Environment:** `Medium_Phone_API_36.0(AVD) - 16` (Android 16) with `FakeRawBleTransport` + `RealBleDeviceDataSource` + `PhysicalMeasurementCoordinator` + `SetExecutionViewModel` + `SetExecutionScreen` + Room v7  
**Physical Hardware Status:** Deferred until hardware-team handoff (no physical ESP32 connected).

---

## 1. Bicep Curl End-to-End (`H5EndToEndWorkoutUiTest`)

- **Test:** `genuinePhysicalCurlAndConnectionLoss_updatesLiveChartAndPersistsToRoom`
- **Exercise:** `ex_bicep_curl` (`bicep_curl_forearm` v2, `SensorPlacement.FOREARM`)
- **Flow Verified:**
  1. BLE discovery, GATT connection, MTU 247, service/notification subscription, and calibrated status (`flags = 0x13`, `whoAmI = 0x6A`).
  2. Valid H4 scoped calibration persisted in Room.
  3. Set started via UI (`button_set_execution_primary`); physical tracking window activated (`isPhysicalLiveActive == true`).
  4. Raw PULSE-IMU-01 `0x81` batch packets injected simulating a 105° forearm pitch curl.
  5. Live chart rendered (`motion_trend_measured_canvas`) and `"Rep #1 • Live"` displayed.
  6. Set finished and persisted to Room v7: 1 `FULL` rep, `MeasurementOrigin.SENSOR_TELEMETRY`, `angularRomDegrees > 85.0`, `linearRomCm == null`.

---

## 2. Back Squat End-to-End (`H7SquatEndToEndWorkoutUiTest`)

- **Test:** `genuinePhysicalSquatRep_updatesLiveChartAndPersistsToRoom`
- **Exercise:** `ex_back_squat` (`squat_thigh` v2, `SensorPlacement.THIGH`)
- **Flow Verified:**
  1. BLE discovery, GATT connection, MTU 247, service/notification subscription, and calibrated status (`flags = 0x13`, `whoAmI = 0x6A`).
  2. Valid H4 scoped thigh calibration (`profileId = "squat_thigh"`) persisted in Room. (Note: an initial mismatch `"back_squat_thigh"` was caught and invalidated by `PhysicalMeasurementCoordinator.resolveReadiness()`, confirming runtime profile compatibility enforcement.)
  3. Set started via UI; `liveMotionChartState.statusLabel` verified to contain `"Thigh"` (`"Live IMU (Thigh)"`).
  4. Raw PULSE-IMU-01 `0x81` batch packets injected simulating a negative-direction `-75°` thigh pitch squat cycle.
  5. Live chart rendered (`motion_trend_measured_canvas`) and `"Rep #1 • Live"` displayed.
  6. Set finished and persisted to Room v7: 1 `FULL` rep, `MeasurementOrigin.SENSOR_TELEMETRY`, `angularRomDegrees > 65.0`, `linearRomCm == null`, and non-blank `profileId` and `trackingWindowId` provenance columns.
