# H1 Transport & Data-Flow Architecture

## 1. H1 Data-Flow Diagram

```mermaid
flowchart LR
    A["Physical IMU (PULSE-IMU-01)"] -->|BLE GATT 9a500002 & 9a500003| B["AndroidBleTransport (Serialized GATT Queue)"]
    B -->|BleTransportEvent| C["Characteristic Dispatcher (UUID-based)"]
    C -->|9a500002 / 9a500003| D["PulseImuPacketDecoder"]
    D -->|DecodedPulseImuPacket| E["PulseImuStreamTracker (Seq/TS Rollover, Gaps, Epochs)"]
    E -->|Typed ImuSample & ImuDeviceStatus| F["DefaultDeviceRepository"]
    F -->|Throttled Snapshot & Controls| G["HardwareDiagnosticsScreen"]
    F -.->|100 Hz Raw ImuSample Flow| H["Future H3 Measurement Engine"]
```

## 2. Key Architectural Guarantees
1. **Serialized GATT Queue (`AndroidBleTransport`):** Descriptor writes (`9a500003` CCCD, then `9a500002` CCCD), initial status read, and binary commands (`CAL`, `RST`, `RAW1`, `RAW0`, `START`, `STOP`) execute one at a time with callback completion and per-operation timeouts.
2. **Stale Callback Isolation:** Every `connectGatt` call increments `activeGattToken`; callbacks from prior `BluetoothGatt` instances are ignored.
3. **UUID-Strict Dispatch (`PulseImuPacketDecoder`):** Packet routing uses characteristic UUID, never payload length, preventing 20-byte Control & Status packets from entering the IMU sample decoder.
4. **Off-Main-Thread Bounded Processing:** Incoming notifications enter a bounded `Channel` (`256` capacity, `DROP_OLDEST` with explicit overflow counter) processed on `Dispatchers.Default`, with UI diagnostics snapshots throttled during 100 Hz streaming.
5. **No Premature Rep Counting:** `RealBleDeviceDataSource` in `PULSE_IMU_V1` mode emits `ImuSample` and `ImuDeviceStatus` only; `DeviceCapabilities.automaticRepEvents` remains `false` until H3/H4/H5.
