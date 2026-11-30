# H2 Capture Format & Analyzer Guide

## 1. Exported Capture Directory (`ble_captures/pulse_h2_<timestamp>/`)
Exported via **Hardware Diagnostics → Export Capture (.zip)** (`FileProvider`):

### `samples.csv`
Columns:
`local_monotonic_ns,conn_gen,stream_epoch,seq,batch_idx,device_ts_us,unwrapped_ts_us,raw_ax,raw_ay,raw_az,raw_gx,raw_gy,raw_gz,ax_mps2,ay_mps2,az_mps2,gx_dps,gy_dps,gz_dps,gyro_cal_applied,raw_mode,calibrating,imu_error,saturated,discontinuity_before,accepted`

### `events.jsonl`
Line-delimited JSON records for:
- `type = "packet"`: `local_monotonic_ns`, `char_uuid`, `conn_gen`, `stream_epoch`, `seq`, `sample_count`, `accepted`, `rejection_reason`, `hex`
- `type = "status"`: `local_monotonic_ns`, `conn_gen`, `stream_epoch`, `detail`
- `type = "gatt_connected" | "disconnected" | "command_confirmed" | "capture_started" | "capture_stopped"`

## 2. Capture Analyzer (`tools/analyze_h2_capture.py`)
```bash
python tools/analyze_h2_capture.py path/to/extracted_capture_dir --source-label physical_capture --out-json report.json
```
Unit-tested via:
```bash
python -m unittest tools/test_analyze_h2_capture.py -v
```
