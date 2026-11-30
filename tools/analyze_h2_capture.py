#!/usr/bin/env python3
"""
H2 Physical BLE Capture Analyzer for PULSE Smart Gym.

Reads `samples.csv` and `events.jsonl` exported by `PulseCaptureWriter` and produces:
- A machine-readable JSON report (`analysis_report.json` or stdout `--json`)
- A human-readable summary

Intervals are computed strictly from `unwrapped_ts_us` within each `(conn_gen, stream_epoch)`
without interpolating missing samples.
"""

import argparse
import csv
import json
import math
import statistics
from pathlib import Path
from typing import Any, Dict, List


def percentile(sorted_values: List[float], p: float) -> float:
    if not sorted_values:
        return 0.0
    if len(sorted_values) == 1:
        return sorted_values[0]
    idx = (len(sorted_values) - 1) * (p / 100.0)
    lo = int(math.floor(idx))
    hi = int(math.ceil(idx))
    if lo == hi:
        return sorted_values[lo]
    frac = idx - lo
    return sorted_values[lo] * (1.0 - frac) + sorted_values[hi] * frac


def analyze_capture(capture_dir: Path, source_label: str = "unknown") -> Dict[str, Any]:
    samples_path = capture_dir / "samples.csv"
    events_path = capture_dir / "events.jsonl"
    if not samples_path.exists():
        raise FileNotFoundError(f"Missing samples.csv in {capture_dir}")
    if not events_path.exists():
        raise FileNotFoundError(f"Missing events.jsonl in {capture_dir}")

    notifications = 0
    imu_notifications = 0
    decoded_samples = 0
    accepted_samples = 0
    duplicate_packets = 0
    out_of_order_packets = 0
    invalid_timestamp_packets = 0
    malformed_packets = 0
    packet_gaps = 0

    imu_arrival_deltas_ms: List[float] = []
    last_imu_arrival_ns = None
    min_mono_ns = None
    max_mono_ns = None

    calibration_transitions: List[str] = []
    connection_transitions: List[str] = []
    firmware_dropped_max = 0
    i2c_errors_max = 0
    last_seq_by_epoch: Dict[tuple, int] = {}

    with events_path.open("r", encoding="utf-8") as ef:
        for line in ef:
            line = line.strip()
            if not line:
                continue
            ev = json.loads(line)
            ts_ns = ev.get("local_monotonic_ns")
            if isinstance(ts_ns, int):
                min_mono_ns = ts_ns if min_mono_ns is None else min(min_mono_ns, ts_ns)
                max_mono_ns = ts_ns if max_mono_ns is None else max(max_mono_ns, ts_ns)

            ev_type = ev.get("type")
            if ev_type == "packet":
                notifications += 1
                sample_count = int(ev.get("sample_count", 0))
                decoded_samples += sample_count
                accepted = bool(ev.get("accepted", False))
                reason = (ev.get("rejection_reason") or "").lower()
                if sample_count > 0:
                    imu_notifications += 1
                    if isinstance(ts_ns, int):
                        if last_imu_arrival_ns is not None:
                            imu_arrival_deltas_ms.append((ts_ns - last_imu_arrival_ns) / 1_000_000.0)
                        last_imu_arrival_ns = ts_ns
                    if accepted:
                        epoch_key = (ev.get("conn_gen"), ev.get("stream_epoch"))
                        seq = int(ev.get("seq", -1))
                        if seq >= 0 and epoch_key in last_seq_by_epoch:
                            delta = (seq - last_seq_by_epoch[epoch_key]) & 0xFFFF
                            if 1 < delta <= 0x7FFF:
                                packet_gaps += delta - 1
                        if seq >= 0:
                            last_seq_by_epoch[epoch_key] = seq
                if not accepted:
                    if "duplicate" in reason:
                        duplicate_packets += 1
                    elif "out-of-order" in reason:
                        out_of_order_packets += 1
                    elif "timestamp" in reason:
                        invalid_timestamp_packets += 1
                    else:
                        malformed_packets += 1
            elif ev_type == "status":
                detail = ev.get("detail", "")
                calibration_transitions.append(detail)
            elif ev_type in ("gatt_connected", "disconnected", "command_confirmed", "capture_started", "capture_stopped"):
                connection_transitions.append(f"{ev_type}: {ev.get('detail', '')}")

    sample_intervals_ms: List[float] = []
    last_ts_by_epoch: Dict[tuple, int] = {}

    with samples_path.open("r", encoding="utf-8") as sf:
        reader = csv.DictReader(sf)
        for row in reader:
            accepted = row.get("accepted", "true").lower() == "true"
            if not accepted:
                continue
            accepted_samples += 1
            epoch_key = (int(row["conn_gen"]), int(row["stream_epoch"]))
            ts_us = int(row["unwrapped_ts_us"])
            discontinuity = row.get("discontinuity_before", "false").lower() == "true"
            if not discontinuity and epoch_key in last_ts_by_epoch:
                dt_ms = (ts_us - last_ts_by_epoch[epoch_key]) / 1000.0
                if dt_ms > 0:
                    sample_intervals_ms.append(dt_ms)
            last_ts_by_epoch[epoch_key] = ts_us

    duration_sec = ((max_mono_ns - min_mono_ns) / 1_000_000_000.0) if (min_mono_ns is not None and max_mono_ns is not None and max_mono_ns > min_mono_ns) else 0.0
    effective_rate_hz = (accepted_samples / duration_sec) if duration_sec > 0 else 0.0

    sorted_intervals = sorted(sample_intervals_ms)
    mean_interval = statistics.mean(sorted_intervals) if sorted_intervals else 0.0
    median_interval = statistics.median(sorted_intervals) if sorted_intervals else 0.0
    p99_interval = percentile(sorted_intervals, 99.0)
    min_interval = sorted_intervals[0] if sorted_intervals else 0.0
    max_interval = sorted_intervals[-1] if sorted_intervals else 0.0

    arrival_jitter_ms = statistics.stdev(imu_arrival_deltas_ms) if len(imu_arrival_deltas_ms) >= 2 else 0.0

    return {
        "source_classification": source_label,
        "capture_dir": str(capture_dir),
        "duration_sec": round(duration_sec, 4),
        "notifications_total": notifications,
        "imu_notifications": imu_notifications,
        "decoded_samples": decoded_samples,
        "accepted_samples": accepted_samples,
        "effective_accepted_rate_hz": round(effective_rate_hz, 3),
        "sensor_interval_ms": {
            "count": len(sorted_intervals),
            "mean": round(mean_interval, 4),
            "median": round(median_interval, 4),
            "p99": round(p99_interval, 4),
            "min": round(min_interval, 4),
            "max": round(max_interval, 4),
        },
        "ble_arrival_jitter_stdev_ms": round(arrival_jitter_ms, 4),
        "packet_gaps": packet_gaps,
        "duplicate_packets": duplicate_packets,
        "out_of_order_packets": out_of_order_packets,
        "invalid_timestamp_packets": invalid_timestamp_packets,
        "malformed_packets": malformed_packets,
        "firmware_dropped_packets_max": firmware_dropped_max,
        "i2c_errors_max": i2c_errors_max,
        "connection_transitions_count": len(connection_transitions),
        "calibration_status_events_count": len(calibration_transitions),
    }


def main() -> None:
    parser = argparse.ArgumentParser(description="Analyze PULSE H2 BLE capture directory.")
    parser.add_argument("capture_dir", type=Path, help="Directory containing samples.csv and events.jsonl")
    parser.add_argument("--source-label", default="physical_capture", choices=["physical_capture", "fixture_test"])
    parser.add_argument("--out-json", type=Path, default=None)
    args = parser.parse_args()

    report = analyze_capture(args.capture_dir, source_label=args.source_label)
    if args.out_json:
        args.out_json.write_text(json.dumps(report, indent=2), encoding="utf-8")

    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
