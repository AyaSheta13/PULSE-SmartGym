import json
import tempfile
import unittest
from pathlib import Path

from tools.analyze_h2_capture import analyze_capture


class TestAnalyzeH2Capture(unittest.TestCase):
    def test_analyze_fixture_capture_metrics(self):
        with tempfile.TemporaryDirectory() as tmp:
            d = Path(tmp)
            samples_csv = d / "samples.csv"
            events_jsonl = d / "events.jsonl"

            samples_csv.write_text(
                "\n".join([
                    "local_monotonic_ns,conn_gen,stream_epoch,seq,batch_idx,device_ts_us,unwrapped_ts_us,"
                    "raw_ax,raw_ay,raw_az,raw_gx,raw_gy,raw_gz,"
                    "ax_mps2,ay_mps2,az_mps2,gx_dps,gy_dps,gz_dps,"
                    "gyro_cal_applied,raw_mode,calibrating,imu_error,saturated,discontinuity_before,accepted",
                    "1000000000,1,1,1,0,1000000,1000000,0,0,16384,0,0,0,0,0,9.80665,0,0,0,true,false,false,false,false,false,true",
                    "1010000000,1,1,1,1,1010000,1010000,0,0,16384,0,0,0,0,0,9.80665,0,0,0,true,false,false,false,false,false,true",
                    "1020000000,1,1,2,0,1020000,1020000,0,0,16384,0,0,0,0,0,9.80665,0,0,0,true,false,false,false,false,false,true",
                    "1030000000,1,1,4,0,1040000,1040000,0,0,16384,0,0,0,0,0,9.80665,0,0,0,true,false,false,false,false,true,true",
                ]),
                encoding="utf-8",
            )

            events_jsonl.write_text(
                "\n".join([
                    json.dumps({"type": "gatt_connected", "local_monotonic_ns": 900000000, "conn_gen": 1, "stream_epoch": 1, "detail": "PULSE-IMU-01"}),
                    json.dumps({"type": "packet", "local_monotonic_ns": 1000000000, "conn_gen": 1, "stream_epoch": 1, "seq": 1, "sample_count": 2, "accepted": True, "rejection_reason": None}),
                    json.dumps({"type": "packet", "local_monotonic_ns": 1020000000, "conn_gen": 1, "stream_epoch": 1, "seq": 2, "sample_count": 1, "accepted": True, "rejection_reason": None}),
                    json.dumps({"type": "packet", "local_monotonic_ns": 1025000000, "conn_gen": 1, "stream_epoch": 1, "seq": 2, "sample_count": 1, "accepted": False, "rejection_reason": "Duplicate sequence 2"}),
                    json.dumps({"type": "packet", "local_monotonic_ns": 1030000000, "conn_gen": 1, "stream_epoch": 1, "seq": 4, "sample_count": 1, "accepted": True, "rejection_reason": None}),
                ]),
                encoding="utf-8",
            )

            report = analyze_capture(d, source_label="fixture_test")
            self.assertEqual(report["source_classification"], "fixture_test")
            self.assertEqual(report["notifications_total"], 4)
            self.assertEqual(report["accepted_samples"], 4)
            self.assertEqual(report["duplicate_packets"], 1)
            self.assertEqual(report["packet_gaps"], 1)
            self.assertEqual(report["sensor_interval_ms"]["mean"], 10.0)
            self.assertEqual(report["sensor_interval_ms"]["p99"], 10.0)


if __name__ == "__main__":
    unittest.main()
