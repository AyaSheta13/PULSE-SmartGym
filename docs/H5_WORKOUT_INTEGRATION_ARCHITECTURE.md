# H5 Workout Integration Architecture

```text
ESP32 PULSE-IMU-01 (BLE GATT 9a500001/2/3)
  -> AndroidBleTransport (connectionToken tagged, gattCloseLock)
  -> PulseImuPacketDecoder + PulseImuStreamTracker
  -> RealBleDeviceDataSource (measurementInputs: Flow<ImuMeasurementInput>)
  -> PulseMotionPipelineAdapter (single serialized engineDispatcher, bounded Channel(64))
  -> PhysicalMeasurementCoordinator
       - resolveReadiness(ownerId, sourceExerciseId)
       - TrackingWindowContext (owner, session, exercise, set, windowId, gen, profile, calRev)
       - LiveMotionChartState (20 Hz throttled rolling buffer, MAX=240 pts, gap breaks)
       - Single authoritative PendingRepDelivery -> DeviceRepEvent
  -> SetExecutionViewModel (synchronized ledgerLock + DeviceEventNormalizer)
  -> RoomWorkoutSessionRepository -> Workout Result / Session Details / History / Progress
```
