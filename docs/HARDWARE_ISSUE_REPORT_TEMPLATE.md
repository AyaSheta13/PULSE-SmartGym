# Hardware Issue Report Template

Use this template when reporting physical ESP32 (`PULSE-IMU-01`) integration or accuracy issues during H0-P / H2-P / H6 testing.

## 1. Environment
- **APK Build / Commit SHA:** 
- **Phone Model & Android Version:** 
- **ESP32 Firmware Version / `whoAmI`:** 
- **Exercise & Placement:** (`ex_bicep_curl` Forearm / `ex_back_squat` Thigh / Other)

## 2. Issue Category
- [ ] BLE Discovery / GATT Connection / MTU
- [ ] Packet Decoding / Sequence Drops / Timestamps
- [ ] Control Commands (`CAL`, `RAW0`, `START`, `STOP`)
- [ ] Calibration Quality / Orientation
- [ ] Rep Counting / Full vs Partial Classification / ROM Accuracy
- [ ] App Crash / UI State

## 3. Reproduction Steps
1. 
2. 
3. 

## 4. Expected vs Observed Behavior
- **Expected:** 
- **Observed:** 

## 5. Diagnostics & Attachments
- Paste exported snapshot from **Device Center → Hardware Diagnostics**:
- Attach capture file / logcat if available:
